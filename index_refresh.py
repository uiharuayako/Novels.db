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

from recoll import recoll, rclconfig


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

    def start(self):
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
            roots = [Path(root).expanduser() for root in shlex.split(config.getConfParam('topdirs') or '')]
            if not roots or any(not os.access(root, os.R_OK | (os.X_OK if root.is_dir() else 0))
                                for root in roots):
                raise RefreshUnavailable('主文库的 topdirs 未配置或无法读取，请检查文库挂载。')
            try:
                recoll.connect(str(self.confdir))
            except OSError as error:
                raise RefreshUnavailable('无法打开已有索引，请检查索引格式和读取权限。') from error
            status = {'state': 'running', 'started': int(time.time())}
            self._save_status(status)
            thread = threading.Thread(target=self._run, args=(descriptor, status), daemon=True)
            thread.start()
            descriptor = None  # The worker now owns the descriptor.
        finally:
            if descriptor is not None:
                os.close(descriptor)

    def _run(self, descriptor, status):
        logger = logging.getLogger(__name__)
        try:
            try:
                result = subprocess.run(
                    ['recollindex', '-c', str(self.confdir)],
                    stdin=subprocess.DEVNULL, pass_fds=(descriptor,))
                status.update(state='failed' if result.returncode else 'succeeded',
                              returncode=result.returncode)
                if result.returncode:
                    logger.error('Recoll incremental refresh exited with code %d', result.returncode)
            except OSError:
                logger.exception('Could not start Recoll incremental refresh')
                status.update(state='failed')
            self._save_status(dict(status, finished=int(time.time())))
        finally:
            os.close(descriptor)
