"""Manage Recoll indexes outside HTTP requests."""
import fcntl
import hashlib
import json
import logging
import os
from pathlib import Path
import shlex
import shutil
import stat
import subprocess
import tempfile
import threading
import time
from urllib.parse import unquote_to_bytes

from recoll import conftree, recoll, rclconfig
import xapian

from accounts import ConflictError, ValidationError


class RefreshUnavailable(RuntimeError):
    pass


def explicit_config_param(config, name):
    """Read a global setting without the system examples (topdirs defaults to ~)."""
    for directory in config.cdirs[:-1]:
        value = conftree.ConfSimple(Path(directory) / 'recoll.conf').get(name)
        if value is not None:
            return value
    return None


def configured_topdirs(config):
    value = explicit_config_param(config, 'topdirs') or ''
    lexer = shlex.shlex(value, posix=True)
    lexer.whitespace_split = True
    lexer.quotes = '"'
    lexer.commenters = ''
    return [Path(root).expanduser() for root in lexer]


def effective_dbdir(config):
    # The native indexer expands '~' before deciding if dbdir is absolute.
    dbdir = config.getConfParam('dbdir')
    cache = config.getConfParam('cachedir') or config.getConfDir()
    return Path(os.path.abspath(os.path.join(os.path.expanduser(cache),
                                          os.path.expanduser('xapiandb' if dbdir is None else dbdir))))


def index_absent(dbdir):
    """Distinguish an unused directory from an occupied or broken database."""
    try:
        mode = dbdir.lstat().st_mode
    except FileNotFoundError:
        return True
    if not stat.S_ISDIR(mode):
        return False
    for entry in dbdir.iterdir():
        info = entry.lstat()
        if entry.name != 'flintlock' or not stat.S_ISREG(info.st_mode) or info.st_nlink != 1 or info.st_size:
            return False
    return True


def overlapping(left, right):
    return left.is_relative_to(right) or right.is_relative_to(left)


def at_or_below(path, root):
    if path.is_relative_to(root):
        return True
    if not root.exists():
        return False
    # Bind mounts can expose the same directory at different canonical paths.
    return any(part.exists() and part.samefile(root) for part in (path, *path.parents))


class IndexRefresh:
    def __init__(self, store_path, confdir, extra_confdirs=(), *, folder_indexes=None, selected=''):
        self.folder_indexes = folder_indexes or {}
        self.selected = selected
        self.confdir = Path(self.folder_indexes[selected] if selected else confdir).resolve()
        self.config_file = self.confdir / 'recoll.conf'
        self.store_path = Path(store_path).resolve()
        self.extra_confdirs = tuple(Path(path).expanduser().resolve() for path in extra_confdirs)
        scope = hashlib.sha256(os.fsencode(self.confdir)).hexdigest()[:24]
        base = f'{store_path}-recoll-refresh-{scope}'
        self.lock_path = Path(base + '.lock')
        self.status_path = Path(base + '.json')

    def _write_reason(self, dbdir, *, create=False):
        if not shutil.which('recollindex'):
            return '服务端未安装 recollindex。'
        writable_index = dbdir.parent if create and self._absent(dbdir) else dbdir
        for path, name in ((self.confdir, 'Recoll 配置目录'), (writable_index, 'Recoll 索引目录')):
            if not path.is_dir() or not os.access(path, os.W_OK | os.X_OK):
                return f'{name}不可写。请检查挂载方式和服务用户权限。'
        return None

    def _allowed_roots(self, roots):
        allowed = shlex.split(os.environ.get('RECOLL_WEBUI_LIBRARY_ROOTS', ''))
        if any(not Path(root).is_absolute() for root in allowed):
            raise RefreshUnavailable('RECOLL_WEBUI_LIBRARY_ROOTS 必须配置为绝对路径。')
        return list(dict.fromkeys([*roots, *(Path(root).resolve() for root in allowed)]))

    def _init_dbdir(self, config, dbdir):
        preferred = os.environ.get('RECOLL_WEBUI_INIT_DBDIR')
        if (preferred and self._absent(self.config_file)
                and not any(explicit_config_param(config, key) is not None for key in ('dbdir', 'cachedir'))):
            target = Path(preferred)
            if not target.is_absolute():
                raise RefreshUnavailable('RECOLL_WEBUI_INIT_DBDIR 必须配置为绝对路径。')
            return target
        return dbdir

    def _safe_dbdir(self, dbdir, roots, config, *, initialize=False):
        dbdir = dbdir.resolve()
        extras = [rclconfig.RclConfig(str(path)) for path in self.extra_confdirs]
        protected = [
            self.store_path,
            *(effective_dbdir(extra).resolve() for extra in extras),
            *self.extra_confdirs,
            *(root.resolve() for extra in extras for root in configured_topdirs(extra)),
            *roots,
        ]
        config_locations = [Path(path).resolve() for path in config.cdirs]
        config_files = [(path / 'recoll.conf').resolve() for path in config_locations]
        if (any(at_or_below(path, dbdir) for path in [*config_locations, *config_files])
                or any(at_or_below(dbdir, path) or at_or_below(path, dbdir) for path in protected)
                or (initialize and any(overlapping(self.confdir, path) for path in protected))):
            raise RefreshUnavailable('索引、文库、配置或账号数据路径重叠，无法安全操作。')
        return dbdir

    def _availability(self, config, dbdir, roots):
        if index_absent(dbdir.resolve()):
            if self.folder_indexes:
                return {'state': 'missing', 'reason': '请在服务器上重建缺失的索引。', 'operations': []}
            target = self._init_dbdir(config, dbdir)
            allowed = self._allowed_roots(roots)
            reason = self._write_reason(target, create=True)
            if not reason and not allowed:
                reason = '未配置允许初始化的文库根目录。请检查 RECOLL_WEBUI_LIBRARY_ROOTS。'
            if not reason:
                try:
                    self._check_initialize(config, target, allowed)
                except RefreshUnavailable as error:
                    reason = str(error)
            return {'state': 'missing', 'reason': reason, 'allowed': allowed, 'operations': [] if reason else ['initialize']}
        try:
            database = xapian.Database(str(dbdir))
            try:
                usable = bool(database.get_metadata(b'RCL_IDX_VERSION_KEY'))
            finally:
                database.close()
        except xapian.Error:
            usable = False
        if not usable:
            return {'state': 'unavailable', 'reason': '无法打开已有索引，请检查索引格式和读取权限。',
                    'operations': []}
        write_reason = self._write_reason(dbdir)
        reason = write_reason
        if not reason and not roots:
            reason = '主文库没有显式配置 topdirs，请检查 Recoll 配置。'
        operations = [] if reason else ['refresh']
        if not self.folder_indexes and not write_reason and not self._absent(self.config_file):
            try:
                target = self._safe_dbdir(dbdir, self._allowed_roots(roots), config)
                self._glass_files(target.iterdir())
            except RefreshUnavailable as error:
                reason = reason or str(error)
            else:
                operations.append('delete')
        return {'state': 'ready', 'reason': reason, 'operations': operations}

    def _settings(self):
        config = rclconfig.RclConfig(str(self.confdir))
        dbdir = effective_dbdir(config)
        roots = list(dict.fromkeys(root.resolve() for root in configured_topdirs(config)))
        return config, dbdir, roots

    def availability(self):
        try:
            config, dbdir, roots = self._settings()
            return dict(self._availability(config, dbdir, roots), roots=roots)
        except (OSError, ValueError, RuntimeError) as error:
            reason = str(error) if isinstance(error, RefreshUnavailable) else '无法读取 Recoll 索引配置，请检查路径和权限。'
            return {'state': 'unavailable', 'reason': reason, 'roots': [], 'operations': []}

    def _read_status(self):
        try:
            return json.loads(self.status_path.read_text(encoding='utf-8'))
        except FileNotFoundError:
            return {'state': 'idle'}

    def status(self):
        status = self._read_status()
        if status['state'] != 'running':
            return status
        # The child inherits the lock, so an interrupted WebUI cannot admit a
        # second scan while the first indexer is still alive.
        with self.lock_path.open('rb') as lock:
            try:
                fcntl.flock(lock, fcntl.LOCK_SH | fcntl.LOCK_NB)
            except BlockingIOError:
                return status
            status = self._read_status()
            if status['state'] == 'running':
                status['state'] = 'interrupted'
            return status

    def _save_status(self, status):
        temporary = self.status_path.with_suffix('.tmp')
        descriptor = os.open(temporary, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(descriptor, 'w', encoding='utf-8') as stream:
            json.dump(status, stream)
        os.replace(temporary, self.status_path)

    def start(self, operation, requested_directories='', clean_missing_directories=False, confirmed=False):
        if operation not in ('initialize', 'refresh', 'delete'):
            raise ValidationError('未知的索引操作。')
        if self.folder_indexes and operation != 'refresh':
            raise ValidationError('分目录索引仅支持增量刷新。')
        if operation == 'delete' and not confirmed:
            raise ValidationError('请确认删除主文库索引。')
        descriptor = os.open(self.lock_path, os.O_RDWR | os.O_CREAT, 0o600)
        try:
            try:
                fcntl.flock(descriptor, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError as error:
                raise ConflictError('已有索引任务正在运行，请等任务结束。') from error
            config, dbdir, roots = self._settings()
            availability = self._availability(config, dbdir, roots)
            if operation not in availability['operations']:
                reason = availability['reason']
                if operation == 'initialize' and availability['state'] == 'ready':
                    reason = '主文库已有索引，可以直接刷新。'
                raise RefreshUnavailable(reason or '主文库尚未建立索引。')
            directories = []
            new_config = None
            if operation == 'initialize':
                dbdir = self._init_dbdir(config, dbdir)
                directories = self._directories(requested_directories, availability['allowed'], absolute=True)
                if not directories:
                    raise ValidationError('请输入至少一个要建立索引的目录。')
                self._check_scan_links(config, directories)
                new_config = self._prepare_config(config, dbdir, directories)
            elif operation == 'refresh':
                if any(not os.access(root, os.R_OK | (os.X_OK if root.is_dir() else 0)) for root in roots):
                    raise RefreshUnavailable('主文库的 topdirs 无法读取，请检查文库挂载。')
                directories = self._directories(requested_directories, roots)
                if not self.selected and any(directory.is_relative_to(root)
                                             for directory in directories for root in self.folder_indexes):
                    raise ValidationError('请切换到对应的子索引，每次只刷新一个索引中的目录。')
                if directories:
                    self._check_scan_links(config, directories)
                    operation = 'rescan'
            else:
                dbdir = self._safe_dbdir(dbdir, self._allowed_roots(roots), config)
            status = {'state': 'running', 'started': int(time.time()), 'operation': operation,
                      'scopes': list(map(str, directories))}
            self._save_status(status)
            thread = threading.Thread(target=self._run,
                                      args=(descriptor, status, dbdir, directories, roots,
                                            clean_missing_directories, new_config),
                                      daemon=True)
            thread.start()
            descriptor = None  # The worker now owns the descriptor.
        finally:
            if descriptor is not None:
                os.close(descriptor)

    @staticmethod
    def _directories(text, roots, *, absolute=False):
        directories = []
        for line in text.replace('\r\n', '\n').split('\n'):
            if not line.strip():
                continue
            if any(ord(char) < 32 or ord(char) == 127 or char in {'"', '\\'} for char in line):
                raise ValidationError('目录路径包含 Recoll 无法安全处理的字符。')
            directory = Path(line)
            if not directory.is_absolute():
                if absolute or len(roots) != 1:
                    raise ValidationError('请输入目录的绝对路径。')
                directory = roots[0] / directory
            try:
                directory = directory.resolve(strict=True)
                os.fsencode(directory).decode('utf-8')
            except (OSError, ValueError, RuntimeError) as error:
                raise ValidationError('所选目录不存在或不可用。') from error
            if any(ord(char) < 32 or ord(char) == 127 or char in {'"', '\\'} for char in str(directory)):
                raise ValidationError('目录路径包含 Recoll 无法安全处理的字符。')
            if not any(directory.is_relative_to(root) for root in roots):
                raise ValidationError('请选择允许访问的文库内的目录。')
            if not directory.is_dir() or not os.access(directory, os.R_OK | os.X_OK):
                raise ValidationError('所选目录不可读取。')
            if directory not in directories:
                directories.append(directory)
        return [path for path in directories if not any(parent in directories for parent in path.parents)]

    @staticmethod
    def _check_scan_links(config, directories):
        for confdir in config.cdirs:
            file = conftree.ConfSimple(Path(confdir) / 'recoll.conf')
            if (conftree.valToBool(file.get('followLinks'))
                    or any(conftree.valToBool(file.get('followLinks', scope))
                           and any(overlapping(Path(scope).expanduser().resolve(), root) for root in directories)
                           for scope in file.getSubKeys_unsorted() if scope)):
                raise RefreshUnavailable('所选目录启用了 Recoll 符号链接跟随，无法保证只扫描所选范围。')

    def _check_initialize(self, config, dbdir, allowed):
        if self.config_file.is_symlink() or (self.config_file.exists() and not self.config_file.is_file()):
            raise RefreshUnavailable('recoll.conf 不是可安全编辑的普通文件。')
        overlays = config.cdirs[:config.cdirs.index(str(self.confdir))]
        if any(conftree.ConfSimple(Path(path) / 'recoll.conf').get('topdirs') is not None for path in overlays):
            raise RefreshUnavailable('RECOLL_CONFTOP 覆盖了 topdirs，请在服务器上调整配置。')
        target = self._safe_dbdir(dbdir, allowed, config, initialize=True)
        if not index_absent(target):
            raise RefreshUnavailable('目标目录已有数据，初始化无法安全继续。')

    def _prepare_config(self, config, dbdir, directories):
        topdirs = ' '.join(f'"{path}"' for path in directories)
        try:
            content = self.config_file.read_bytes()
        except FileNotFoundError:
            content = b''
        newline = b'\r\n' if b'\r\n' in content else b'\n'
        output = [f'topdirs = {topdirs}'.encode('utf-8') + newline]
        if dbdir != effective_dbdir(config):
            name = str(dbdir)
            if name != name.strip() or any(ord(char) < 32 or char == '\\' for char in name):
                raise RefreshUnavailable('索引路径包含 Recoll 无法安全处理的字符。')
            output.append(f'dbdir = {name}'.encode('utf-8') + newline)

        # Recoll allows continued assignments and per-directory sections.
        # Replace only global topdirs and keep every other line, including comments.
        global_section = True
        pending = []
        logical = b''
        for line in content.splitlines(keepends=True):
            part = line.strip()
            if not pending and (not part or part.startswith(b'#')):
                output.append(line)
                continue
            pending.append(line)
            logical = (logical + line.rstrip(b'\r\n')).strip()
            if logical.endswith(b'\\'):
                logical = logical[:-1]
                continue
            if logical.startswith(b'['):
                global_section = not logical.strip(b'[] \t')
            key, separator, _ = logical.partition(b'=')
            if not (global_section and separator and key.strip() == b'topdirs'):
                output.extend(pending)
            pending.clear()
            logical = b''
        if pending:
            raise RefreshUnavailable('recoll.conf 结尾有未结束的续行，请先修正配置。')
        return b''.join(output)

    def _write_config(self, new_config, dbdir):
        mode = self.config_file.stat().st_mode if self.config_file.exists() else 0o600
        with tempfile.NamedTemporaryFile(dir=self.confdir, prefix='.webui-recoll-', delete=False) as stream:
            name = Path(stream.name)
            try:
                stream.write(new_config)
                stream.flush()
                os.fchmod(stream.fileno(), stat.S_IMODE(mode))
                if not index_absent(dbdir.resolve()):
                    raise RefreshUnavailable('目标索引已有数据，初始化已停止。')
                name.replace(self.config_file)
            finally:
                name.unlink(missing_ok=True)

    @staticmethod
    def _glass_files(entries):
        data_files = {'iamglass', 'docdata.glass', 'position.glass', 'postlist.glass',
                      'spelling.glass', 'synonym.glass', 'termlist.glass'}
        files = set()
        for entry in entries:
            info = entry.lstat()
            if (entry.name not in data_files | {'flintlock'}
                    or not stat.S_ISREG(info.st_mode) or info.st_nlink != 1):
                raise RefreshUnavailable('索引目录包含其他文件或链接，无法安全删除。')
            files.add(entry.name)
        if not {'iamglass', 'flintlock'} <= files:
            raise RefreshUnavailable('仅支持删除独立的 Recoll Xapian Glass 索引。')
        return files - {'flintlock'}

    def _delete(self, dbdir):
        descriptor = os.open(dbdir, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
        try:
            # Open the exact database without creating it, and hold the same
            # native write lock that an external Recoll/Xapian writer uses.
            entries = Path(f'/proc/self/fd/{descriptor}')
            self._glass_files(entries.iterdir())
            try:
                database = xapian.WritableDatabase(str(entries), xapian.DB_OPEN | xapian.DB_BACKEND_GLASS)
            except xapian.DatabaseLockError as error:
                raise RefreshUnavailable('索引正被其他进程写入，请等任务结束。') from error
            except xapian.Error as error:
                raise RefreshUnavailable('无法安全打开主文库索引进行删除。') from error
            try:
                if not database.get_metadata(b'RCL_IDX_VERSION_KEY'):
                    raise RefreshUnavailable('无法确认数据库由 Recoll 创建。')
                for name in sorted(self._glass_files(entries.iterdir()) - {'iamglass'}):
                    os.unlink(name, dir_fd=descriptor)
                os.unlink('iamglass', dir_fd=descriptor)
            finally:
                database.close()
        finally:
            os.close(descriptor)

    @staticmethod
    def _index_paths(database, query):
        cursor = database.query()
        cursor.execute(query)
        while documents := cursor.fetchmany(256):
            for document in documents:
                url = document.url or ''
                if url.startswith('file:///'):
                    yield Path(os.path.normpath(os.fsdecode(unquote_to_bytes(url[7:]))))

    @staticmethod
    def _absent(path):
        try:
            path.lstat()
        except (FileNotFoundError, NotADirectoryError):
            return True
        return False

    def _missing_document_paths(self, directories, roots, clean_missing_directories):
        if any(not folder.is_dir() or not os.access(folder, os.R_OK | os.X_OK) for folder in directories):
            raise OSError('A library directory is inaccessible')
        if clean_missing_directories and any(
            not os.access(root, os.R_OK | (os.X_OK if root.is_dir() else 0)) for root in roots
        ):
            raise OSError('A library root is inaccessible')
        database = recoll.connect(str(self.confdir))
        vanished = set()
        if clean_missing_directories:
            vanished = {path for path in self._index_paths(database, 'mime:inode/directory')
                        if any(root in path.parents for root in roots) and self._absent(path)}
        missing = vanished.copy()
        folders = [*directories, *(folder for folder in vanished if vanished.isdisjoint(folder.parents))]
        for folder in folders:
            escaped = str(folder).replace('\\', '\\\\').replace('"', '\\"')
            missing.update(path for path in self._index_paths(database, f'dir:"{escaped}"')
                           if folder in path.parents and self._absent(path))
        return sorted(path for path in missing if self._absent(path))

    def _run(self, descriptor, status, dbdir, directories, roots, clean_missing_directories, new_config):
        logger = logging.getLogger(__name__)
        try:
            try:
                operation = status['operation']
                if operation == 'delete':
                    self._delete(dbdir)
                else:
                    command = ['recollindex', '-c', str(self.confdir)]
                    options = {'stdin': subprocess.DEVNULL, 'pass_fds': (descriptor,), 'check': True}
                    if operation == 'initialize':
                        self._write_config(new_config, dbdir)
                    if operation == 'rescan':
                        for directory in directories:
                            subprocess.run([*command, '-r', str(directory)], **options)
                    else:
                        subprocess.run(command, **options)
                if operation == 'rescan':
                    missing = [os.fsencode(path) for path in
                               self._missing_document_paths(directories, roots, clean_missing_directories)]
                    lines = [path for path in missing if b'\n' not in path]
                    if lines:
                        subprocess.run([*command, '-e'], input=b'\n'.join(lines) + b'\n',
                                       pass_fds=(descriptor,), check=True)
                    for path in missing:
                        if b'\n' in path:
                            subprocess.run([*command, '-e', path], **options)
                if operation == 'initialize':
                    recoll.connect(str(self.confdir)).close()
                status.update(state='succeeded', returncode=0)
            except RefreshUnavailable as error:
                logger.warning('Recoll index operation refused: %s', error)
                status.update(state='failed', error=str(error))
            except subprocess.CalledProcessError as error:
                logger.error('Recoll index operation exited with code %d', error.returncode)
                status.update(state='failed', returncode=error.returncode)
            except Exception:
                logger.exception('Recoll index operation failed')
                status.update(state='failed')
            self._save_status(dict(status, finished=int(time.time())))
        finally:
            os.close(descriptor)
