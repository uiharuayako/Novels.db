"""Admin index lifecycle against a disposable, real Recoll database."""
from contextlib import contextmanager
from html import unescape
import os
import shlex
import shutil
import subprocess
import sys
import time
from types import SimpleNamespace
from urllib.parse import urlsplit

import pytest
from webtest import TestApp

from test_webui_integration import _site, client_for, post_form


ADMIN_INDEX = '/admin/index'


@pytest.fixture
def library(tmp_path, monkeypatch):
    pytest.importorskip('recoll.recoll')
    if not shutil.which('recollindex'):
        pytest.skip('recollindex is required')
    books, second, index = (tmp_path / name for name in ('books', '第二 文库', 'mounted-index'))
    for directory in (books, second, index):
        directory.mkdir()
    monkeypatch.setenv('RECOLL_WEBUI_INIT_DBDIR', str(index))
    monkeypatch.setenv('RECOLL_WEBUI_LIBRARY_ROOTS', shlex.join(map(str, (books, second))))
    with contextmanager(_site)(tmp_path, monkeypatch, SimpleNamespace(books=books, index=index)) as site:
        site.config_file = site.config / 'recoll.conf'
        site.config_file.unlink()
        site.index = index
        site.second = second
        yield site


def submit(client, action, status=303, **data):
    return post_form(client, ADMIN_INDEX, {'action': action, **data}, status=status)


def wait_for_job(client, message):
    deadline = time.monotonic() + 10
    while True:
        page = client.get(ADMIN_INDEX)
        if 'role="status">正在' in page.text and time.monotonic() < deadline:
            time.sleep(0.05)
        else:
            assert message in page.text
            return page


def hit_count(client, query):
    return len(client.get('/api/search', {'query': query}).json['items'])


def test_initialize_and_rescan_multiple_directories(library, monkeypatch):
    left = library.books / '中文 & 目录'
    right = library.second / "book's directory"
    skipped = library.books / 'unselected'
    partial_left, partial_right, outside_scope = left / 'one', right / 'two', right / 'unselected'
    for folder in (left, right, skipped, partial_left, partial_right, outside_scope):
        folder.mkdir()
    (partial_left / 'old.txt').write_text('leftstaletoken')
    (partial_right / 'original.txt').write_text('rightoriginaltoken')
    (outside_scope / 'outside.txt').write_text('rightoutsidestaletoken')
    (skipped / 'hidden.txt').write_text('unselectedtoken')
    (left / 'indirect').symlink_to(skipped, target_is_directory=True)
    escape = library.books / 'escape'
    escape.symlink_to(library.root / 'extra', target_is_directory=True)
    (library.root / 'extra').mkdir()
    selection = f'{left}\r\n{right}'

    client = client_for(library, prefix='/library')
    TestApp(library.app).post(ADMIN_INDEX, status=401)
    member = client_for(library, 'bob')
    member.get(ADMIN_INDEX, status=403)
    submit(member, 'initialize', status=403, initial_directories=selection)
    client.post(ADMIN_INDEX, {'action': 'initialize'}, status=403)
    assert '主文库索引尚未建立' in client.get(ADMIN_INDEX).text
    assert not list(library.config.iterdir())
    assert not list(library.index.iterdir())
    assert 'Recoll 索引尚未建立' in client.get('/api/search', {'query': 'leftstaletoken'}, status=503).text
    with monkeypatch.context() as isolated:
        isolated.delenv('RECOLL_WEBUI_LIBRARY_ROOTS')
        submit(client, 'initialize', status=503, initial_directories=selection)
    submit(client, 'unknown', status=400)
    submit(client, 'initialize', status=400, initial_directories=f'{left}\n{escape}')
    unsupported = library.books / 'contains"quotes'
    unsupported.mkdir()
    submit(client, 'initialize', status=400, initial_directories=f'{left}\n{unsupported}')
    assert not list(library.config.iterdir())
    assert not list(library.index.iterdir())

    response = submit(client, 'initialize', initial_directories=selection)
    assert urlsplit(response.location).path == '/library' + ADMIN_INDEX
    index_page = wait_for_job(client, '初始化索引已完成')
    assert str(left) in unescape(index_page.text)
    assert str(right) in unescape(index_page.text)
    assert (library.index / 'iamglass').is_file()
    assert not (library.config / 'xapiandb').exists()
    assert hit_count(client, 'leftstaletoken') == hit_count(client, 'rightoriginaltoken') == 1
    assert hit_count(client, 'unselectedtoken') == 0
    config = library.config_file.read_bytes()
    submit(client, 'initialize', status=503, initial_directories=str(skipped))
    assert library.config_file.read_bytes() == config

    (partial_left / 'old.txt').unlink()
    (partial_left / 'new.txt').write_text('leftnewtoken')
    (partial_right / 'new.txt').write_text('rightnewtoken')
    (outside_scope / 'outside.txt').unlink()
    (outside_scope / 'new.txt').write_text('rightoutsidenewtoken')
    submit(client, 'refresh', status=400, directories=f'{partial_left}\n{skipped}')
    assert hit_count(client, 'leftnewtoken') == 0
    submit(client, 'refresh', directories=f'{partial_left}\n{partial_right}\n{partial_left}')
    results = unescape(wait_for_job(client, '增量刷新已完成').text)
    assert str(partial_left) in results and str(partial_right) in results
    assert hit_count(client, 'leftnewtoken') == hit_count(client, 'rightnewtoken') == 1
    assert hit_count(client, 'leftstaletoken') == hit_count(client, 'rightoutsidenewtoken') == 0
    assert hit_count(client, 'rightoutsidestaletoken') == 1


def test_delete_respects_locks_and_recovers_existing_index(library, monkeypatch):
    pytest.importorskip('xapian')
    fcntl = pytest.importorskip('fcntl')
    index_identity = library.index.stat().st_ino
    book = library.books / 'before.txt'
    book.write_text('originalnoveltoken')
    original_config = (
        f'# Recoll options\n'
        f'topdirs = "{library.books}" \\\n'
        f'  "{library.second}"\n'
        f'dbdir = {library.index}\n'
        f'idxnoautopurge = 1\n\n'
        f'[{library.books}]\n'
        f'topdirs = per-directory-setting\n'
        f'followLinks = 0\n'
    )
    library.config_file.write_text(original_config, encoding='utf-8')
    subprocess.run(['recollindex', '-c', str(library.config)], check=True, capture_output=True, timeout=20)
    client = client_for(library)
    submit(client, 'delete', status=400)
    assert hit_count(client, 'originalnoveltoken') == 1

    # Same main index reached through a second config is protected.
    extra = library.root / 'extra-conf'
    extra.mkdir()
    extra_config = extra / 'recoll.conf'
    extra_config.write_text(f'dbdir = {library.index}\n', encoding='utf-8')
    monkeypatch.setenv('RECOLL_EXTRACONFDIRS', str(extra))
    submit(client, 'delete', status=503, confirm_delete='1')
    monkeypatch.delenv('RECOLL_EXTRACONFDIRS')

    foreign = library.index / 'unrelated.txt'
    foreign.write_text('not index data')
    submit(client, 'delete', status=503, confirm_delete='1')
    assert foreign.read_text() == 'not index data'
    foreign.unlink()
    assert hit_count(client, 'originalnoveltoken') == 1

    from index_refresh import IndexRefresh

    manager = IndexRefresh(library.store.path, library.config)
    with manager.lock_path.open('wb') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        submit(client, 'refresh', status=409)
        submit(client, 'initialize', status=409, initial_directories=str(library.books))
        submit(client, 'delete', status=409, confirm_delete='1')

    lock_file = library.index / 'flintlock'
    lock_inode = lock_file.stat().st_ino
    script = 'import sys, xapian; db = xapian.WritableDatabase(sys.argv[1], xapian.DB_OPEN); print("ready", flush=True); sys.stdin.read()'
    with subprocess.Popen([sys.executable, '-c', script, str(library.index)],
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as writer:
        try:
            assert writer.stdout.readline().strip() == 'ready'
            submit(client, 'delete', confirm_delete='1')
            wait_for_job(client, '索引正被其他进程写入')
            assert hit_count(client, 'originalnoveltoken') == 1
        finally:
            writer.stdin.close()
            writer.wait(timeout=10)

    account_identity = os.stat(library.store.path).st_ino
    submit(client, 'delete', confirm_delete='1')
    wait_for_job(client, '删除索引已完成')
    assert library.index.stat().st_ino == index_identity
    assert list(library.index.iterdir()) == [lock_file]
    assert lock_file.stat().st_ino == lock_inode
    assert library.config_file.read_text(encoding='utf-8') == original_config
    assert book.read_text() == 'originalnoveltoken'
    assert os.stat(library.store.path).st_ino == account_identity
    assert 'Recoll 索引尚未建立' in client.get('/api/search', {'query': 'originalnoveltoken'}, status=503).text

    submit(client, 'initialize', initial_directories=str(library.books))
    wait_for_job(client, '初始化索引已完成')
    assert library.config_file.read_text(encoding='utf-8') == (
        f'topdirs = "{library.books}"\n'
        + original_config.replace(f'topdirs = "{library.books}" \\\n  "{library.second}"\n', '')
    )
    assert lock_file.stat().st_ino == lock_inode
    assert hit_count(client, 'originalnoveltoken') == 1
