"""Run the configured Recoll indexer's incremental pass outside HTTP requests."""
import fcntl
import hashlib
import json
import logging
import os
from pathlib import Path
import shlex
import shutil
import subprocess
import threading
import time
from urllib.parse import unquote_to_bytes

from recoll import recoll, rclconfig

from accounts import ValidationError


class RefreshUnavailable(RuntimeError):
    pass


class IndexRefresh:
    def __init__(self, store_path, confdir, dbdir):
        self.confdir = Path(confdir).absolute()
        self.dbdir = Path(dbdir).resolve()
        scope = hashlib.sha256(os.fsencode(self.dbdir)).hexdigest()[:24]
        base = f'{store_path}-recoll-refresh-{scope}'
        self.lock_path = Path(base + '.lock')
        self.status_path = Path(base + '.json')

    def unavailable(self):
        if not shutil.which('recollindex'):
            return '服务端未安装 recollindex。'
        if not (self.confdir / 'recoll.conf').is_file():
            return '找不到主文库的 recoll.conf。'
        if not self.dbdir.is_dir():
            return '找不到已有的 Recoll 索引目录。'
        for path, name in ((self.confdir, 'Recoll 配置目录'), (self.dbdir, 'Recoll 索引目录')):
            if not os.access(path, os.W_OK | os.X_OK):
                return f'{name}不可写。请检查挂载方式和服务用户权限。'
        return None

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

    def start(self, requested_directory='', clean_missing_directories=False):
        reason = self.unavailable()
        if reason:
            raise RefreshUnavailable(reason)
        descriptor = os.open(self.lock_path, os.O_RDWR | os.O_CREAT, 0o600)
        try:
            try:
                fcntl.flock(descriptor, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError:
                return
            config = rclconfig.RclConfig(str(self.confdir))
            roots = [Path(root).expanduser().resolve() for root in shlex.split(config.getConfParam('topdirs') or '')]
            if not roots or any(not os.access(root, os.R_OK | (os.X_OK if root.is_dir() else 0))
                                for root in roots):
                raise RefreshUnavailable('主文库的 topdirs 未配置或无法读取，请检查文库挂载。')
            directory = None
            if requested_directory:
                directory = Path(requested_directory)
                if not directory.is_absolute():
                    if len(roots) != 1:
                        raise ValidationError('文库有多个根目录，请从文件浏览选择目录，或使用绝对路径。')
                    directory = roots[0] / directory
                try:
                    directory = directory.resolve(strict=True)
                except (OSError, ValueError, RuntimeError) as error:
                    raise ValidationError('所选目录不存在或不可用。') from error
                if not any(directory.is_relative_to(root) for root in roots):
                    raise ValidationError('请选择主文库内的目录。')
                if not directory.is_dir() or not os.access(directory, os.R_OK | os.X_OK):
                    raise ValidationError('所选目录不可读取。')
            try:
                recoll.connect(str(self.confdir))
            except OSError as error:
                raise RefreshUnavailable('无法打开已有索引，请检查索引格式和读取权限。') from error
            status = {'state': 'running', 'started': int(time.time())}
            if directory is not None:
                status['scope'] = str(directory)
            self._save_status(status)
            thread = threading.Thread(target=self._run,
                                      args=(descriptor, status, directory, roots, clean_missing_directories),
                                      daemon=True)
            thread.start()
            descriptor = None  # The worker now owns the descriptor.
        finally:
            if descriptor is not None:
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

    def _missing_document_paths(self, directory, roots, clean_missing_directories):
        if any(not root.is_dir() or not os.access(root, os.R_OK | os.X_OK) for root in [*roots, directory]):
            raise OSError('A library directory is inaccessible')
        database = recoll.connect(str(self.confdir))
        vanished = set()
        if clean_missing_directories:
            vanished = {path for path in self._index_paths(database, 'mime:inode/directory')
                        if any(root in path.parents for root in roots) and self._absent(path)}
        missing = vanished.copy()
        folders = [directory, *(folder for folder in vanished if vanished.isdisjoint(folder.parents))]
        for folder in folders:
            escaped = str(folder).replace('\\', '\\\\').replace('"', '\\"')
            missing.update(path for path in self._index_paths(database, f'dir:"{escaped}"')
                           if folder in path.parents and self._absent(path))
        return sorted(path for path in missing if self._absent(path))

    def _run(self, descriptor, status, directory, roots, clean_missing_directories):
        logger = logging.getLogger(__name__)
        try:
            try:
                command = ['recollindex', '-c', str(self.confdir)]
                scan = command if directory is None else [*command, '-r', str(directory)]
                options = {'stdin': subprocess.DEVNULL, 'pass_fds': (descriptor,), 'check': True}
                subprocess.run(scan, **options)
                if directory is not None:
                    missing = [os.fsencode(path) for path in
                               self._missing_document_paths(directory, roots, clean_missing_directories)]
                    lines = [path for path in missing if b'\n' not in path]
                    if lines:
                        subprocess.run([*command, '-e'], input=b'\n'.join(lines) + b'\n',
                                       pass_fds=(descriptor,), check=True)
                    for path in missing:
                        if b'\n' in path:
                            subprocess.run([*command, '-e', path], **options)
                status.update(state='succeeded', returncode=0)
            except subprocess.CalledProcessError as error:
                logger.error('Recoll incremental refresh exited with code %d', error.returncode)
                status.update(state='failed', returncode=error.returncode)
            except Exception:
                logger.exception('Recoll incremental refresh failed')
                status.update(state='failed')
            self._save_status(dict(status, finished=int(time.time())))
        finally:
            os.close(descriptor)
