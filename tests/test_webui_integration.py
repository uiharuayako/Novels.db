"""Real Recoll + Bottle + SQLite integration, confined to temporary directories.

These tests require the system Recoll Python bindings and ``recollindex``. They
never connect to an existing Recoll configuration or a running web service.
"""
import importlib.util
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
import csv
import io
import json
import os
from pathlib import Path
import shutil
import sqlite3
import subprocess
import sys
import threading
from types import SimpleNamespace
import time
from urllib.parse import parse_qs, parse_qsl, urlencode, urlsplit, urlunsplit
import uuid

import bottle
import pytest
from webtest import TestApp

from accounts import Store


REPOSITORY = Path(__file__).resolve().parents[1]
PASSWORD = 'integration account password long enough!'


@pytest.fixture(scope='module')
def recoll_index(tmp_path_factory):
    pytest.importorskip('recoll.recoll', reason='system Recoll Python bindings are required')
    if not shutil.which('recollindex'):
        pytest.skip('recollindex is required for the real-index integration tests')
    root = tmp_path_factory.mktemp('recoll-integration-index')
    books, config, index = root / 'books', root / 'conf', root / 'index'
    books.mkdir()
    config.mkdir()
    (books / 'alpha.txt').write_text('sharedgalaxy alphatoken universes\nA first chapter with enough bytes for Range.\n', encoding='utf-8')
    (books / 'beta.txt').write_text('sharedgalaxy betatoken universe\nThe second book has a different chapter.\n', encoding='utf-8')
    (books / 'attack.txt').write_text('markupattack <img src=x onerror=alert(1)> and <script>alert(1)</script>\n', encoding='utf-8')
    (books / 'README').write_text('extensionlessreadme\nThis document is plain text without a filename extension.\n', encoding='utf-8')
    (books / 'danger.html').write_text('<!doctype html><html><head><title>Sandbox book</title></head><body>sharedgalaxy gammapulse<script>fetch("/api/account")</script><form action="/logout" method="post"><button>submit</button></form></body></html>', encoding='utf-8')
    (config / 'recoll.conf').write_text(
        f'topdirs = {books}\ndbdir = {index}\nindexstemminglanguages = english\n'
        f'loglevel = 1\nlogfilename = {root / "index.log"}\n', encoding='utf-8')
    result = subprocess.run(['recollindex', '-c', str(config), '-z'], capture_output=True, text=True, timeout=45)
    assert result.returncode == 0, result.stderr[-4000:] or result.stdout[-4000:]
    return SimpleNamespace(root=root, books=books, index=index)


@pytest.fixture(scope='module')
def continuity_index(tmp_path_factory):
    pytest.importorskip('recoll.recoll', reason='system Recoll Python bindings are required')
    if not shutil.which('recollindex'):
        pytest.skip('recollindex is required for the real-index integration tests')
    import zipfile
    root = tmp_path_factory.mktemp('recoll-continuity-index')
    books, config, index = root / 'books', root / 'conf', root / 'index'
    books.mkdir()
    config.mkdir()
    (books / 'paged.txt').write_text(''.join(f'pagedcontinuitytoken line {number:04d} ' + 'ordinary text ' * 10 + '\n' for number in range(90)), encoding='utf-8')
    (books / 'chinese').mkdir()
    (books / 'chinese' / 'preview.txt').write_text(
        '远处街道上亮起了灯。列车拐过弯道，晴空下的田野和村庄渐渐远去。\n' * 10, encoding='utf-8')
    with zipfile.ZipFile(books / 'indexed-members.zip', 'w') as archive:
        archive.writestr('one.txt', 'memberoneuniquetoken <literal> only member one')
        archive.writestr('two.txt', 'membertwouniquetoken only member two')
    (config / 'recoll.conf').write_text(
        f'topdirs = {books}\ndbdir = {index}\nindexstemminglanguages = english\n'
        f'loglevel = 1\nlogfilename = {root / "index.log"}\ntextfilepagekbs = 1\n', encoding='utf-8')
    result = subprocess.run(['recollindex', '-c', str(config), '-z'], capture_output=True, text=True, timeout=45)
    assert result.returncode == 0, result.stderr[-4000:] or result.stdout[-4000:]
    return SimpleNamespace(root=root, books=books, index=index)


def _site(tmp_path, monkeypatch, recoll_index):
    config = tmp_path / 'recoll-config'
    config.mkdir()
    base_config = (
        f'topdirs = {recoll_index.books}\ndbdir = {recoll_index.index}\n'
        'indexstemminglanguages = english\nwebui_perpage = 1\nwebui_stem = 0\n'
        'webui_collapsedups = 0\nwebui_logquery = 0\n')
    (config / 'recoll.conf').write_text(base_config, encoding='utf-8')
    cache = tmp_path / 'cache'
    cache.mkdir()
    monkeypatch.setenv('RECOLL_CONFDIR', str(config))
    monkeypatch.setenv('RECOLL_WEBUI_DB_PATH', str(tmp_path / 'app.sqlite3'))
    monkeypatch.setenv('RECOLL_TMPDIR', str(cache))
    monkeypatch.setenv('RECOLL_WEBUI_COOKIE_SECURE', 'auto')
    monkeypatch.delenv('RECOLL_EXTRACONFDIRS', raising=False)
    monkeypatch.delenv('RECOLL_WEBUI_TRUSTED_PROXIES', raising=False)
    store = Store()
    store.initialize()
    alice = store.create_user('alice', PASSWORD, role='admin', must_change_password=False)
    bob = store.create_user('bob', PASSWORD, must_change_password=False)
    app = bottle.Bottle()
    app.catchall = False  # Surface implementation failures with their real traceback.
    name = '_recoll_webui_integration_' + uuid.uuid4().hex
    spec = importlib.util.spec_from_file_location(name, REPOSITORY / 'webui.py')
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    template_paths = list(bottle.TEMPLATE_PATH)
    try:
        bottle.default_app.push(app)
        try:
            spec.loader.exec_module(module)
        finally:
            assert bottle.default_app.pop() is app
        result = SimpleNamespace(app=app, module=module, store=store, alice=alice, bob=bob,
                                 config=config, base_config=base_config, books=recoll_index.books,
                                 root=tmp_path)
        yield result
    finally:
        sys.modules.pop(name, None)
        bottle.TEMPLATE_PATH[:] = template_paths


@pytest.fixture
def site(tmp_path, monkeypatch, recoll_index):
    yield from _site(tmp_path, monkeypatch, recoll_index)


@pytest.fixture
def continuity_site(tmp_path, monkeypatch, continuity_index):
    yield from _site(tmp_path, monkeypatch, continuity_index)


def client_for(site, username='alice', prefix=''):
    client = TestApp(site.app, extra_environ={'SCRIPT_NAME': prefix} if prefix else {})
    page = client.get('/login')
    form = page.forms[0]
    form['username'], form['password'] = username, PASSWORD
    form.submit(status=302)
    return client


def identity(client):
    return client.get('/api/account').json


def post_json(client, path, data, status=200):
    return client.post_json(path, data, headers={'X-CSRF-Token': identity(client)['csrf']}, status=status)


def post_form(client, path, data=None, status=(302, 303)):
    return client.post(path, dict(data or {}, csrf=identity(client)['csrf']), status=status)


def local_url(value):
    parsed = urlsplit(value)
    return urlunsplit(('', '', parsed.path, parsed.query, ''))


def changed_query(value, **changes):
    parsed = urlsplit(value)
    query = {key: values[-1] for key, values in parse_qs(parsed.query, keep_blank_values=True).items()}
    query.update(changes)
    return urlunsplit(('', '', parsed.path, urlencode(query), ''))


def book_for(client, query='alphatoken'):
    return client.get('/api/reader/book', {'query': query, 'resnum': 0}).json['book']


def web_reader_data(client, reader):
    script = next(script.text for script in reader.html.select('script') if 'window.RECOLL_READER =' in script.text)
    config = json.loads(script.split('=', 1)[1].strip().rstrip(';'))
    prefix = client.extra_environ.get('SCRIPT_NAME', '')
    params = parse_qsl(config['queryString'], keep_blank_values=True)
    if config['mode'] == 'book':
        params.append(('include_directory', '1'))
    path = config['apiBase'][len(prefix):] + '/' + config['mode']
    return config, client.get(path, params).json


def search_for(client, query='sharedgalaxy'):
    response = post_form(client, '/search', {'query': query, 'sort': 'filename', 'ascending': '1'}, status=303)
    return local_url(response.location)


def history_rows(site, user=None):
    return site.store.list_searches((user or site.alice)['id'])['items']


def found(response):
    return int(response.html.find(id='found').find('b').text)


def progress_body(client, book, revision=0, sequence=1, writer='reader-one', value=37.5):
    return {'handle': book['openHandle'], 'position': {'version': 1, 'format': 'txt', 'chunkIndex': 0, 'charOffset': 23},
            'revision': revision, 'writer_id': writer, 'writer_seq': sequence,
            'epoch': identity(client)['settings']['progress_epoch'],
            'content_version': book['contentVersion'], 'progress': value}


@pytest.mark.parametrize('scoped,clean_missing', [(False, False), (True, False), (True, True)])
def test_admin_incremental_index_refresh_updates_moved_paths(tmp_path, monkeypatch, scoped, clean_missing):
    recoll = pytest.importorskip('recoll.recoll', reason='system Recoll Python bindings are required')
    if not shutil.which('recollindex'):
        pytest.skip('recollindex is required for the real-index integration tests')

    books, config, index = (tmp_path / name for name in ('books', 'conf', 'index'))
    books.mkdir()
    config.mkdir()
    small = books / 'Small'
    small.mkdir()
    source = small if scoped else books
    (source / 'moved.txt').write_text('movetokensample', encoding='utf-8')
    (books / 'stable.txt').write_text('stabletokensample', encoding='utf-8')
    (source / 'deleted.txt').write_text('deletedtokensample', encoding='utf-8')
    former = books / 'former'
    former.mkdir()
    (former / 'other.txt').write_text('formerpathsample', encoding='utf-8')
    (config / 'recoll.conf').write_text(f'topdirs = {books}\ndbdir = {index}\n', encoding='utf-8')
    subprocess.run(['recollindex', '-c', str(config)], check=True, capture_output=True, timeout=45)

    with contextmanager(_site)(tmp_path, monkeypatch, SimpleNamespace(books=books, index=index)) as site:
        def indexed_paths(query):
            cursor = recoll.connect(str(site.config)).query()
            count = cursor.execute(query)
            return [doc.url for doc in cursor.fetchmany(count)] if count else []

        path = '/admin/index'
        TestApp(site.app).post(path, status=401)
        member = client_for(site, 'bob')
        assert path not in member.get('/').text
        member.get(path, status=403)
        post_form(member, path, status=403)

        admin = client_for(site, prefix='/library')
        assert '/library/admin/index' in admin.get('/').text
        admin.post(path, status=403)
        post_form(admin, path, {'directory': str(tmp_path)}, status=400)
        assert indexed_paths('movetokensample') == [(source / 'moved.txt').as_uri()]

        target = small / 'organized'
        target.mkdir()
        (source / 'moved.txt').rename(target / 'moved.txt')
        (source / 'deleted.txt').unlink()
        (target / 'new.txt').write_text('newtokensample', encoding='utf-8')
        (former / 'other.txt').rename(target / 'other.txt')
        former.rmdir()
        (books / 'outside.txt').write_text('outsidetokensample', encoding='utf-8')

        page = admin.get(path, {'directory': 'Small'} if scoped else {})
        assert '增量刷新索引' in page.text
        form = next(form for form in page.forms.values() if form.action == '/library' + path)
        assert form['directory'].value == ('Small' if scoped else '')
        form['clean_missing_directories'].checked = clean_missing
        response = form.submit(status=303)
        assert urlsplit(response.location).path == '/library' + path
        deadline = time.monotonic() + 10
        while '正在增量刷新' in (page := admin.get(path)).text and time.monotonic() < deadline:
            time.sleep(0.05)
        assert '增量刷新已完成' in page.text
        assert indexed_paths('movetokensample') == [(target / 'moved.txt').as_uri()]
        assert indexed_paths('newtokensample') == [(target / 'new.txt').as_uri()]
        assert indexed_paths('stabletokensample') == [(books / 'stable.txt').as_uri()]
        assert not indexed_paths('deletedtokensample')
        assert indexed_paths('outsidetokensample') == ([] if scoped else [(books / 'outside.txt').as_uri()])
        expected = [(target / 'other.txt').as_uri()]
        if scoped and not clean_missing:
            expected.append((former / 'other.txt').as_uri())
        assert sorted(indexed_paths('formerpathsample')) == sorted(expected)
        items = admin.get('/api/search', {'query': 'movetokensample'}).json['items']
        assert len(items) == 1
        assert items[0]['folder_path'] == 'books/Small/organized'


def test_native_search_auth_paging_and_stable_document_identity(site):
    (site.config / 'recoll.conf').write_text(
        site.base_config + 'webui_nojsoncsv = 1\nwebui_maxperpage = 1\n', encoding='utf-8')
    TestApp(site.app).get('/api/search', {'query': 'sharedgalaxy'}, status=401)
    client = client_for(site, prefix='/library')
    client.post_json('/api/search', {'query': 'sharedgalaxy'}, status=403)
    first = post_json(client, '/api/search', {'query': 'sharedgalaxy'}).json
    assert first['page'] == 1 and first['next_page'] == 2 and first['search_id']
    assert first['total'] == 3 and first['page_size'] == 1
    assert len(first['items']) == 1 and len(history_rows(site)) == 1
    second = client.get('/api/search', {
        'query': 'sharedgalaxy', 'page': 2, 'search_id': first['search_id'],
    }).json
    assert second['page'] == 2 and len(second['items']) == 1
    assert first['items'][0]['document_id'] != second['items'][0]['document_id']
    for result in (first, second):
        snippet = result['items'][0]['snippet']
        assert 'sharedgalaxy' in snippet
        assert '<span' not in snippet
    assert len(history_rows(site)) == 1

    searched = client.get('/api/search', {'query': 'alphatoken'}).json['items'][0]
    assert set(searched) == {'title', 'format', 'snippet', 'document_id', 'folder', 'folder_path', 'author', 'modified'}
    assert searched['folder_path'] == 'books'
    assert searched['folder'] == 'books' and searched['modified'] == time.strftime(
        '%Y-%m-%d', time.localtime((site.books / 'alpha.txt').stat().st_mtime))
    assert searched['format'] == 'txt' and 'alphatoken' in searched['snippet']
    opened = client.get('/files/open', {'path': str(site.books / 'alpha.txt')}, status=303)
    assert parse_qs(urlsplit(opened.location).query)['document_id'] == [searched['document_id']]
    assert client.get('/api/reader/book', {'document_id': searched['document_id']}).json['book']['name'] == 'alpha.txt'
    client.get('/json', {'query': 'alphatoken'}, status=403)
    empty = client.get('/api/search', {'query': 'tokennotinlibrary'}).json
    assert empty['total'] == 0 and not empty['items'] and empty['next_page'] is None


def test_native_search_history_scoped_replay_and_deletion(site):
    path = '/api/search/history'
    TestApp(site.app).get(path, status=401)
    client = client_for(site, prefix='/library')
    client.get(path, {'cursor': 'invalid'}, status=400)
    post_json(client, '/api/search', {'query': 'tokennotinlibrary'})
    client.get(search_for(client, 'sharedgalaxy'))
    fields = {'query': '', 'dir': 'books', 'before': '2001', 'stem': '1', 'ascending': '1'}
    filtered = post_json(client, '/api/search', fields).json
    assert client_for(site, 'bob').get(path).json['items'] == []
    response = client.get(path)
    assert 'no-store' in response.headers['Cache-Control']
    page = response.json
    assert page['enabled'] and page['next_cursor'] is None
    latest, earlier, empty = page['items']
    assert empty['result_count'] == 0
    assert latest == {'id': filtered['search_id'], 'params': fields, 'result_count': filtered['total'],
                      'completed_at': int(history_rows(site)[0]['completed_at'] * 1000)}
    assert earlier['params'] == {'query': 'sharedgalaxy', 'sort': 'filename', 'ascending': '1'}
    assert earlier['result_count'] == 3
    site.store.save_settings(site.alice['id'], flags={'search_history_enabled': False})
    assert post_json(client, '/api/search', earlier['params']).json['total'] == 3
    assert client.get(path).json == dict(page, enabled=False)
    post_form(client, '/history/search/delete', {'id': latest['id']})
    assert client.get(path).json['items'] == [earlier, empty]


def test_native_search_filters_and_return_to_first_page(site):
    TestApp(site.app).get('/api/search/options', status=401)
    site.store.save_settings(site.alice['id'], preferences={'perpage': 50})
    client = client_for(site)
    options = client.get('/api/search/options').json
    assert options['dirs'] == ['books'] and options['page_size'] == 20
    assert not options['locked'] and not options['stem']
    fields = dict(query='sharedgalaxy', dir='books', after='2000', before='2099-12',
                  sort='filename', ascending='1', perpage='2', stem='1', collapsedups='1')
    first = post_json(client, '/api/search', fields).json
    assert first['total'] == 3 and first['page_size'] == 2 and first['next_page'] == 2
    assert [item['title'] for item in first['items']] == ['alpha.txt', 'beta.txt']
    page = dict(fields, search_id=first['search_id'])
    last = client.get('/api/search', dict(page, page=2)).json
    assert last['page'] == 2 and last['next_page'] is None and len(last['items']) == 1
    assert client.get('/api/search', dict(page, page=1)).json == first
    event, = history_rows(site)
    assert event['query'] == dict(query='sharedgalaxy', dir='books', after='2000', before='2099-12',
                                  sort='filename', ascending=1)
    assert event['settings_snapshot']['stem'] == event['settings_snapshot']['collapsedups'] == 1
    assert not client.get('/api/search/options').json['stem']
    assert post_json(client, '/api/search', {'query': '', 'dir': 'books'}).json['total'] > 0
    assert post_json(client, '/api/search', dict(fields, before='2001')).json['total'] == 0
    for invalid in ({'after': '2025/1'}, {'sort': 'invalid'}, {'dir': []}, {'perpage': '0'}, {'stem': '2'}):
        post_json(client, '/api/search', dict(fields, **invalid), status=400)


def test_native_search_respects_locked_settings(site):
    (site.config / 'recoll.conf').write_text(site.base_config + 'webui_nosettings = 1\n', encoding='utf-8')
    client = client_for(site)
    assert client.get('/api/search/options').json['locked']
    result = post_json(client, '/api/search', {'query': 'universe', 'stem': '1', 'perpage': '20'}).json
    assert result['total'] == 1 and result['page_size'] == 1


def test_native_search_folder_choices_with_shallow_web_defaults(site):
    library = site.root / 'library'
    (library / 'fiction').mkdir(parents=True)
    config = site.base_config.replace(str(site.books), str(library)) + 'webui_dirdepth = 0\n'
    (site.config / 'recoll.conf').write_text(config, encoding='utf-8')
    client = client_for(site)
    assert client.get('/api/search/options').json['dirs'] == ['library', 'library/fiction']
    site.store.save_settings(site.alice['id'], preferences={'dirdepth': 0})
    assert client.get('/api/search/options').json['dirs'] == ['library']
    (site.config / 'recoll.conf').write_text(config + 'webui_nosettings = 1\n', encoding='utf-8')
    assert client_for(site, 'bob').get('/api/search/options').json['dirs'] == ['library']


def test_native_search_has_expandable_plain_text_preview(continuity_site):
    (continuity_site.config / 'recoll.conf').write_text(
        continuity_site.base_config + 'webui_context = 25\nwebui_maxchars = 300\n', encoding='utf-8')
    client = client_for(continuity_site)
    result = post_json(client, '/api/search', {'query': 'pagedcontinuitytoken'}).json
    snippet = result['items'][0]['snippet']
    assert 300 < len(snippet) <= 2000
    assert 'pagedcontinuitytoken' in snippet and '<span' not in snippet
    form = next(form for form in client.get('/settings').forms.values() if form.action.endswith('/set'))
    assert form['context'].value == '25' and form['maxchars'].value == '300'
    chinese = client.get('/api/search', {'query': '晴空'}).json['items'][0]['snippet']
    assert '晴空' in chinese and len(chinese) > 200
    continuity_site.store.save_settings(continuity_site.alice['id'], preferences={'context': 25, 'maxchars': 300})
    shorter = client.get('/api/search', {'query': '晴空'}).json['items'][0]['snippet']
    assert '晴空' in shorter and len(shorter) < len(chinese)


def test_search_folder_opens_file_browser_and_preserves_custom_mounts(site):
    client = client_for(site, prefix='/library')
    result = client.get('/results', {'query': 'alphatoken'}).html.select_one('.search-result')
    link = result.select_one('a.app-folder-name')
    assert link.get_text() == site.books.name
    target = urlsplit(link['href'])
    assert target.path == '/library/files'
    folder = parse_qs(target.query)['path'][0]
    assert folder == str(site.books)
    assert client.get('/api/files', {'path': folder}).json['path'] == folder
    assert not result.select('.search-result-url')
    post_form(client, '/set', {f'mount_{site.books}': 'https://files.example.org/archive'})
    mapped = client.get('/results', {'query': 'alphatoken'}).html.select_one('.search-result')
    assert mapped.select_one('.search-result-url a')['href'] == 'https://files.example.org/archive'
    assert mapped.select_one('a.app-folder-name')['href'] == link['href']


def test_search_event_completes_once_and_reads_never_add_events(site):
    client = client_for(site)
    target = search_for(client)
    event_id = parse_qs(urlsplit(target).query)['search_id'][0]
    assert history_rows(site) == []  # POST creates a pending event, not a fake success.
    assert site.store.get_search(site.alice['id'], event_id)['status'] == 'pending'
    first = client.get(target)
    assert found(first) == 3
    assert len(first.html.select('.search-result')) == 1
    assert first.html.select_one('.app-result-heading .app-folder-name').get_text() == site.books.name
    assert history_rows(site)[0]['result_count'] == 3
    completed_at = history_rows(site)[0]['completed_at']
    client.get(target)
    client.get(changed_query(target, page=2))
    client.get(changed_query(target, page=0))
    query = urlsplit(target).query
    client.get('/json?' + query + '&page=0')
    client.get('/csv?' + query + '&page=0')
    client.get('/preview/0?' + query)
    client.get('/download/0?' + query)
    client.get('/reader?' + query + '&resnum=0')
    book_for(client)
    assert len(history_rows(site)) == 1
    assert history_rows(site)[0]['completed_at'] == completed_at
    repeated = search_for(client)
    client.get(repeated)
    assert len(history_rows(site)) == 2  # A second deliberate submit is a new event.


def test_legacy_get_zero_results_execution_failure_and_disabled_history(site):
    client = client_for(site)
    client.get('/results', {'query': 'sharedgalaxy'})
    assert history_rows(site) == []
    zero = search_for(client, 'certainlymissingwordzz')
    assert found(client.get(zero)) == 0
    assert history_rows(site)[0]['result_count'] == 0
    failed = search_for(client, 'AND')
    failed_id = parse_qs(urlsplit(failed).query)['search_id'][0]
    client.get(failed, status=400)
    assert site.store.get_search(site.alice['id'], failed_id)['status'] == 'failed'
    assert len(history_rows(site)) == 1
    site.store.save_settings(site.alice['id'], flags={'search_history_enabled': False})
    target = search_for(client)
    assert 'search_id=' not in target
    client.get(target)
    with sqlite3.connect(site.store.path) as connection:
        assert connection.execute("SELECT COUNT(*) FROM search_history WHERE status='pending'").fetchone()[0] == 0
    assert len(history_rows(site)) == 1


def test_search_timeout_stops_worker_keeps_server_responsive_and_records_failure(site, monkeypatch):
    client = client_for(site)
    target = search_for(client)
    event_id = parse_qs(urlsplit(target).query)['search_id'][0]
    (site.config / 'recoll.conf').write_text(
        site.base_config + 'webui_search_timeout = 2\n', encoding='utf-8')
    run, popen = subprocess.run, subprocess.Popen
    started, children = threading.Event(), []

    def capture_child(*args, **kwargs):
        child = popen(*args, **kwargs)
        children.append(child)
        started.set()
        return child

    def stalled_worker(command, **kwargs):
        assert Path(command[-1]).name == 'search_worker.py'
        assert kwargs['timeout'] == 2
        return run([sys.executable, '-c', 'import time; time.sleep(60)'], **kwargs)

    with monkeypatch.context() as patched:
        patched.setattr(site.module.subprocess, 'run', stalled_worker)
        patched.setattr(site.module.subprocess, 'Popen', capture_child)
        with ThreadPoolExecutor(max_workers=1) as executor:
            waiting = executor.submit(client.get, target, status=504)
            assert started.wait(3)
            TestApp(site.app).get('/login', status=200)
            assert children[0].poll() is None  # Other requests finish while search is running.
            response = waiting.result(timeout=5)

    assert '搜索超时' in response.text and '2 秒' in response.text
    assert len(children) == 1 and children[0].returncode < 0
    assert site.store.get_search(site.alice['id'], event_id)['status'] == 'failed'
    assert history_rows(site) == []
    assert found(client.get(search_for(client))) == 3
    assert len(history_rows(site)) == 1


def test_search_snapshots_are_not_restored_for_another_account(site):
    alice, bob = client_for(site), client_for(site, 'bob')
    site.store.save_settings(site.alice['id'], preferences={'stem': 1})
    target = search_for(alice, 'universe')
    site.store.save_settings(site.alice['id'], preferences={'stem': 0})
    # The initiating event keeps its captured stemming setting despite a later
    # settings change in another tab. The actual Recoll result count proves it.
    assert found(alice.get(target)) == 2
    assert history_rows(site)[0]['settings_snapshot']['stem'] == 1
    assert found(bob.get(target)) == 1
    assert history_rows(site, site.bob) == []
    assert history_rows(site)[0]['result_count'] == 2
    foreign_id = history_rows(site)[0]['id']
    own_replay = post_form(bob, '/search', {'query': 'universe', 'sort': 'filename', 'ascending': '1', 'replay_id': foreign_id}, status=303)
    assert found(bob.get(local_url(own_replay.location))) == 1
    assert history_rows(site, site.bob)[0]['settings_snapshot']['stem'] == 0


@pytest.mark.parametrize('pause_recording', [False, True])
def test_retained_history_replays_snapshot_after_other_deletion_or_recording_pause(site, pause_recording):
    client = client_for(site)
    site.store.save_settings(site.alice['id'], preferences={'stem': 1})
    original = search_for(client, 'universe')
    assert found(client.get(original)) == 2
    survivor_id = history_rows(site)[0]['id']
    disposable = search_for(client, 'alphatoken')
    client.get(disposable)
    disposable_id = history_rows(site)[0]['id']
    assert disposable_id != survivor_id
    post_form(client, '/history/search/delete', {'id': disposable_id})
    site.store.save_settings(site.alice['id'], preferences={'stem': 0},
                             flags={'search_history_enabled': False} if pause_recording else None)
    history = client.get('/history')
    replay_form = next(form for form in history.forms.values() if 'replay_id' in form.fields)
    assert replay_form['replay_id'].value == survivor_id
    replay = replay_form.submit(status=303)
    destination = local_url(replay.location)
    assert found(client.get(destination)) == 2
    assert len(history_rows(site)) == (1 if pause_recording else 2)
    if pause_recording:
        with sqlite3.connect(site.store.path) as connection:
            assert connection.execute("SELECT COUNT(*) FROM search_history WHERE status='pending'").fetchone()[0] == 0
    else:
        assert parse_qs(urlsplit(destination).query)['search_id'][0] != survivor_id
    assert site.store.get_search(site.alice['id'], survivor_id)['settings_snapshot']['stem'] == 1


def test_snapshot_keeps_old_result_navigation_and_replay_consistent_with_current_admin_policy(site):
    client = client_for(site)
    site.store.save_settings(site.alice['id'], preferences={'stem': 1})
    original = search_for(client, 'universe')
    assert found(client.get(original)) == 2
    original_id = parse_qs(urlsplit(original).query)['search_id'][0]
    site.store.save_settings(site.alice['id'], preferences={'stem': 0})
    # Restoring an old event must also govern routes resolving a result number.
    query = urlsplit(original).query
    preview = client.get('/preview/1?' + query)
    assert 'betatoken' in preview.text
    assert b'betatoken' in client.get('/download/1?' + query).body
    history = client.get('/history')
    form = next(form for form in history.forms.values() if 'replay_id' in form.fields)
    assert form['replay_id'].value == original_id
    replay = form.submit(status=303)
    replay_url = local_url(replay.location)
    replay_id = parse_qs(urlsplit(replay_url).query)['search_id'][0]
    assert replay_id != original_id
    assert site.store.get_search(site.alice['id'], replay_id)['settings_snapshot']['stem'] == 1
    assert found(client.get(replay_url)) == 2
    assert len(history_rows(site)) == 2
    # A subsequent administrator lock takes priority over every old snapshot.
    (site.config / 'recoll.conf').write_text(site.base_config + 'webui_nosettings = 1\nwebui_stem = 0\n', encoding='utf-8')
    assert found(client.get(original)) == 1
    client.get('/preview/1?' + query, status=404)
    locked_history = client.get('/history')
    locked_form = next(form for form in locked_history.forms.values() if 'replay_id' in form.fields)
    locked_replay = locked_form.submit(status=303)
    locked_url = local_url(locked_replay.location)
    assert found(client.get(locked_url)) == 1
    locked_id = parse_qs(urlsplit(locked_url).query)['search_id'][0]
    assert site.store.get_search(site.alice['id'], locked_id)['settings_snapshot']['stem'] == 0


def test_search_clear_prevents_old_result_refresh_from_recreating_history(site):
    client = client_for(site)
    target = search_for(client)
    client.get(target)
    post_form(client, '/history/search/delete')
    assert history_rows(site) == []
    assert found(client.get(target)) == 3
    assert history_rows(site) == []


@pytest.mark.parametrize('query,highlight', [('filename:attack.txt', 1), ('filename:attack.txt', 0), ('markupattack', 1), ('markupattack', 0)])
def test_plaintext_abstract_fallback_never_executes_document_markup(site, query, highlight):
    client = client_for(site)
    # Field-only searches produce no matching text abstract in real Recoll, so
    # the web interface must escape its plain-text stored-abstract fallback.
    result = client.get('/results', {'query': query, 'highlight': highlight})
    assert found(result) == 1
    snippet = result.html.select_one('.search-result-snippet')
    assert 'markupattack' in snippet.get_text()
    assert 'rclmatch' not in snippet.get_text()
    assert '<img src=x onerror=alert(1)>' in snippet.get_text()
    if query == 'markupattack':
        assert bool(snippet.select_one('.search-result-highlight')) == bool(highlight)
    assert snippet.find('img') is None
    assert snippet.find('script') is None


def test_bookshelf_is_account_scoped_and_is_independent_of_history(site):
    alice, bob = client_for(site), client_for(site, 'bob')
    book = book_for(alice)
    assert book['folder_name'] == site.books.name
    post_json(alice, '/api/bookshelf/add', {'handle': book['openHandle']})
    shelf = alice.get('/bookshelf')
    assert book['title'] in shelf.text
    assert shelf.html.select_one('.account-book-body .app-folder-name').get_text() == site.books.name
    assert book['title'] not in bob.get('/bookshelf').text
    post_json(bob, '/api/bookshelf/remove', {'document_id': book['documentId']}, status=404)
    post_json(bob, '/api/bookshelf/add', {'handle': book['openHandle']}, status=403)
    post_form(alice, '/history/reading/clear', {'include_progress': '1'})
    assert site.store.is_on_shelf(site.alice['id'], book['documentId'])
    assert site.store.list_readings(site.alice['id'])['items'] == []
    assert site.store.get_progress(site.alice['id'], book['documentId']) is None
    # The shared document library does permit Bob to obtain his own handle.
    own = bob.get('/api/reader/book', {'document_id': book['documentId']}).json['book']
    post_json(bob, '/api/bookshelf/add', {'handle': own['openHandle']})
    post_form(alice, '/bookshelf/remove', {'document_id': book['documentId']})
    assert not site.store.is_on_shelf(site.alice['id'], book['documentId'])
    assert site.store.is_on_shelf(site.bob['id'], book['documentId'])


def test_book_document_id_reopens_without_old_search_or_result_position(site):
    client = client_for(site)
    first = book_for(client)
    client.get('/results', {'query': 'betatoken', 'sort': 'filename', 'ascending': '1'})
    reopened = client.get('/api/reader/book', {'document_id': first['documentId'], 'query': 'betatoken', 'resnum': 99999}).json['book']
    assert reopened['documentId'] == first['documentId']
    assert reopened['path'] == str(site.books / 'alpha.txt')
    assert b'alphatoken' in client.get(reopened['url']).body
    folder = client.get('/api/reader/folder', {'document_id': first['documentId']}).json
    same = next(item for item in folder['items'] if item['path'] == first['path'])
    assert same['documentId'] == first['documentId']
    assert site.store.list_readings(site.alice['id'])['items'] == []
    assert site.store.get_progress(site.alice['id'], first['documentId']) is None


def test_extensionless_plaintext_keeps_indexed_format_when_reopened_by_document_id(site):
    client = client_for(site)
    results = client.get('/results', {'query': 'extensionlessreadme'})
    assert found(results) == 1
    assert any('/reader?' in link.get('href', '') for link in results.html.select('.search-result a'))
    original = book_for(client, 'extensionlessreadme')
    assert original['format'] == 'txt'
    assert original['path'] == str(site.books / 'README')
    reopened = client.get('/api/reader/book', {'document_id': original['documentId']}).json['book']
    assert reopened['documentId'] == original['documentId']
    assert reopened['format'] == 'txt'
    _, web_data = web_reader_data(client, client.get('/reader', {'document_id': reopened['documentId']}))
    directory = web_data['directory']
    assert {item['name'] for item in directory['items']} >= {'README', 'alpha.txt'}
    reopened = directory['items'][directory['currentIndex']]
    assert reopened['documentId'] == original['documentId']
    manifest = client.get(reopened['manifestUrl']).json
    assert manifest['format'] == 'txt'
    assert manifest['chunkCount'] >= 1
    chunk = client.get(manifest['contentUrl'] + '/0').json
    assert 'extensionlessreadme' in chunk['text']
    assert b'extensionlessreadme' in client.get(reopened['url']).body

    other = book_for(client, 'betatoken')
    unknown = site.books / 'unregistered-extensionless'
    unknown.write_text('Unregistered document without an extension')
    try:
        _, web_data = web_reader_data(client, client.get('/reader', {'document_id': other['documentId']}))
        siblings = {item['name']: item for item in web_data['directory']['items']}
        assert unknown.name not in siblings
        assert siblings['README']['documentId'] == original['documentId']
        manifest = client.get(siblings['README']['manifestUrl']).json
        assert 'extensionlessreadme' in client.get(manifest['contentUrl'] + '/0').json['text']
    finally:
        unknown.unlink()


def test_txt_contents_are_indexed_without_downloading_all_chunks(site):
    # The cached outline uses the same LF/UTF-16 coordinate system as DOM text.
    text = '🙂 opening\r\n第一章 山间清晨\r\nordinary text\r第二回 归途\r\nChapter 3 Evening\n'
    raw = text.encode('utf-8')
    chunks = site.module.split_txt_chunks(raw)
    toc = site.module.build_txt_outline(raw, chunks)
    assert [item['label'] for item in toc] == ['第一章 山间清晨', '第二回 归途', 'Chapter 3 Evening']
    normalized = text.replace('\r\n', '\n').replace('\r', '\n')
    for item in toc:
        decoded = normalized.encode('utf-16-le')[item['textOffset'] * 2:][:item['matchLength'] * 2].decode('utf-16-le')
        assert decoded == item['label']
        assert item['index'] == 0
    client = client_for(site)
    manifest = client.get(book_for(client)['manifestUrl']).json
    assert manifest['toc'] == []  # No background whole-book request is needed.


def test_reader_bytes_range_and_html_are_sandboxed_and_bound_to_each_session(site):
    alice, bob = client_for(site), client_for(site, 'bob')
    book = book_for(alice)
    response = alice.get(book['url'], headers={'Range': 'bytes=0-11'}, status=206)
    assert response.body == (site.books / 'alpha.txt').read_bytes()[:12]
    assert response.headers['Content-Range'].startswith('bytes 0-11/')
    assert 'no-store' in response.headers['Cache-Control']
    assert response.headers['X-Content-Type-Options'] == 'nosniff'
    assert "script-src 'none'" in response.headers['Content-Security-Policy']
    bob.get(book['url'], status=403)
    another_alice = client_for(site)
    another_alice.get(book['url'], status=403)  # Same user, different session.
    html = book_for(alice, 'gammapulse')
    raw = alice.get(html['url'])
    assert '<script>' in raw.text  # CSP is applied even when original HTML is returned.
    policy = raw.headers['Content-Security-Policy']
    assert 'sandbox allow-same-origin' in policy and "form-action 'none'" in policy
    assert 'allow-scripts' not in policy
    preview = alice.get('/preview/0', {'query': 'gammapulse'})
    assert "script-src 'none'" in preview.headers['Content-Security-Policy']
    download = alice.get('/download/0', {'query': 'gammapulse'})
    assert download.headers['Content-Disposition'].startswith('attachment;')
    token = alice.cookies['recoll_session']
    post_form(alice, '/logout', status=200)
    alice.get(book['url'], status=401)
    assert site.store.get_session(token) is None
    login = client_for(site)
    login.get(book['url'], status=403)
    login.get('/staticdoc/' + str(site.store.path).lstrip('/'), status=404)


def test_legacy_word_results_preview_embeds_document_images(tmp_path, monkeypatch):
    pytest.importorskip('recoll.recoll')
    if not shutil.which('soffice') or not shutil.which('recollindex'):
        pytest.skip('LibreOffice Writer and Recoll are required')
    books, confdir, index = tmp_path / 'books', tmp_path / 'index-conf', tmp_path / 'index'
    books.mkdir()
    confdir.mkdir()
    source = tmp_path / 'word-preview.html'
    png = ('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8A'
           'AwMCAO+aemgAAAAASUVORK5CYII=')
    source.write_text(f'<html><body><h1>wordpreviewtoken</h1><img src="data:image/png;base64,{png}">'
                      '</body></html>', encoding='utf-8')
    profile = (tmp_path / 'lo-profile').as_uri()
    subprocess.run(['soffice', '--headless', f'-env:UserInstallation={profile}', '--convert-to',
                    'doc:MS Word 97', '--outdir', str(books), str(source)],
                   check=True, capture_output=True, timeout=30)
    assert (books / 'word-preview.doc').is_file()
    (confdir / 'recoll.conf').write_text(f'topdirs = {books}\ndbdir = {index}\nloglevel = 1\n')
    subprocess.run(['recollindex', '-c', str(confdir), '-z'], check=True, capture_output=True, timeout=45)

    with contextmanager(_site)(tmp_path, monkeypatch, SimpleNamespace(books=books, index=index)) as word_site:
        client = client_for(word_site)
        result = client.get('/results', {'query': 'wordpreviewtoken'})
        preview_url = result.html.select_one('.search-result .app-result-primary')['href']
        preview = client.get(preview_url)
        assert preview.html.select_one('img')['src'].startswith('data:image/')
        # LibreOffice can put a line break before the highlighted word in its HTML.
        assert preview.html.select_one('.search-result-highlight').get_text(strip=True) == 'wordpreviewtoken'
        assert "script-src 'none'" in preview.headers['Content-Security-Policy']


def test_only_explicit_open_creates_reading_then_cas_and_clear_prevent_late_writes(site):
    client = client_for(site)
    book = book_for(client)
    manifest = client.get(book['manifestUrl']).json
    client.get(manifest['contentUrl'] + '/0')
    assert site.store.list_readings(site.alice['id'])['items'] == []
    path = '/api/reader/progress/' + book['documentId']
    assert client.get(path).json['position'] is None
    initial = post_json(client, '/api/reader/open', {'handle': book['openHandle']}).json
    assert initial['reading_recorded'] and initial['progress_enabled']
    assert len(site.store.list_readings(site.alice['id'])['items']) == 1
    assert '尚未保存位置' in client.get('/history').text
    assert '还没有保存的阅读进度' in client.get('/history?tab=progress').text
    first_body = progress_body(client, book)
    first = post_json(client, path, first_body).json
    assert first['revision'] == 1
    assert first['progress'] == 37.5
    assert post_json(client, path, first_body).json['revision'] == 1  # Identical retry.
    stale = progress_body(client, book, writer='other-device', value=70)
    conflict = post_json(client, path, stale, status=409).json
    assert conflict['current']['revision'] == 1
    assert client.get(path).json['progress'] == 37.5
    post_json(client, '/api/bookshelf/add', {'handle': book['openHandle']})
    assert '已读 38%' in client.get('/bookshelf').text
    readings = site.store.list_readings(site.alice['id'])
    reading_page = client.get('/history?tab=reading')
    assert '已读 38%' in reading_page.text
    assert '3750%' not in client.get('/bookshelf').text
    assert site.store.list_readings(site.alice['id']) == readings
    assert client.get(path).json['revision'] == 1
    link = reading_page.html.select_one('.account-history-list .account-button')['href']
    _, resumed = web_reader_data(client, client.get(link))
    assert resumed['book']['documentId'] == book['documentId']
    assert client.get(path).json['position'] == first_body['position']

    remove = next(form for form in reading_page.forms.values() if form.action.endswith('/history/reading/delete'))
    assert local_url(remove.submit().location) == '/history?tab=reading&changed=reading'
    assert book['title'] not in client.get('/history?tab=reading').text
    progress_page = client.get('/history?tab=progress')
    assert book['title'] in progress_page.text
    assert progress_page.html.select_one('progress')['value'] == '37.5'
    clear = next(form for form in progress_page.forms.values() if form.action.endswith('/history/progress/delete'))
    client.post(clear.action, {'document_id': book['documentId']}, status=403)
    assert local_url(clear.submit().location) == '/history?tab=progress&changed=progress'
    assert book['title'] not in client.get('/history?tab=progress').text
    assert client.get(path).json['position'] is None
    assert site.store.is_on_shelf(site.alice['id'], book['documentId'])

    fresh = client.get('/api/reader/book', {'document_id': book['documentId']}).json['book']
    post_json(client, '/api/reader/open', {'handle': fresh['openHandle']})
    post_json(client, path, progress_body(client, fresh))
    progress_page = client.get('/history?tab=progress')
    clear_all = next(form for form in progress_page.forms.values() if 'include_progress' in form.fields)
    assert local_url(clear_all.submit().location) == '/history?tab=progress&changed=reading-all'
    assert client.get(path).json['position'] is None
    post_json(client, '/api/reader/open', {'handle': fresh['openHandle']}, status=409)
    post_json(client, path, first_body, status=409)
    assert site.store.list_readings(site.alice['id'])['items'] == []
    assert site.store.get_progress(site.alice['id'], book['documentId']) is None
    assert '还没有保存的阅读进度' in client.get('/history?tab=progress').text
    assert site.store.is_on_shelf(site.alice['id'], book['documentId'])
    fresh = client.get('/api/reader/book', {'document_id': book['documentId']}).json['book']
    post_json(client, '/api/reader/open', {'handle': fresh['openHandle']})
    assert len(site.store.list_readings(site.alice['id'])['items']) == 1


def test_progress_enabled_with_recent_reading_disabled_and_folder_resume_use_document_identity(site):
    client = client_for(site)
    site.store.save_settings(site.alice['id'], flags={'reading_history_enabled': False})
    book = book_for(client)
    folder = client.get('/api/reader/folder', {'document_id': book['documentId']}).json
    selected = next(item for item in folder['items'] if item['path'].endswith('beta.txt'))
    post_json(client, '/api/reader/open', {'handle': selected['openHandle']})
    assert site.store.list_readings(site.alice['id'])['items'] == []
    assert site.store.get_progress(site.alice['id'], selected['documentId']) is not None
    path = '/api/reader/progress/' + selected['documentId']
    post_json(client, path, progress_body(client, selected, value=None))
    saved = client.get('/history?tab=progress')
    assert '已保存位置' in saved.text
    assert not saved.html.select('progress')
    assert '还没有阅读记录' in client.get('/history').text
    resumed = client.get('/api/reader/folder', {'document_id': book['documentId']}).json
    assert resumed['items'][resumed['currentIndex']]['documentId'] == selected['documentId']
    bob = client_for(site, 'bob')
    other = bob.get('/api/reader/folder', {'document_id': book['documentId']}).json
    assert other['items'][other['currentIndex']]['documentId'] == book['documentId']


def test_progress_is_private_even_when_a_document_id_is_shared(site):
    alice, bob = client_for(site), client_for(site, 'bob')
    first = book_for(alice)
    path = '/api/reader/progress/' + first['documentId']
    post_json(alice, '/api/reader/open', {'handle': first['openHandle']})
    post_json(alice, path, progress_body(alice, first, value=42.5))
    assert bob.get(path, {'user_id': site.alice['id']}).json['position'] is None
    post_json(bob, '/api/reader/open', {'handle': first['openHandle'], 'user_id': site.alice['id']}, status=403)
    post_json(bob, path, dict(progress_body(alice, first), user_id=site.alice['id']), status=403)
    own = bob.get('/api/reader/book', {'document_id': first['documentId']}).json['book']
    post_json(bob, '/api/reader/open', {'handle': own['openHandle']})
    body = dict(progress_body(bob, own, value=12), user_id=site.alice['id'])
    post_json(bob, path, body)
    assert alice.get(path).json['progress'] == 42.5
    assert bob.get(path).json['progress'] == 12
    assert alice.get('/history?tab=progress').html.select_one('progress')['value'] == '42.5'
    assert bob.get('/history?tab=progress', {'user_id': site.alice['id']}).html.select_one('progress')['value'] == '12.0'
    assert '4250%' not in alice.get('/history?tab=reading').text


def test_reading_history_remains_independent_when_progress_is_disabled(site):
    client = client_for(site)
    site.store.save_settings(site.alice['id'], flags={'progress_sync_enabled': False})
    book = book_for(client)
    result = post_json(client, '/api/reader/open', {'handle': book['openHandle']}).json
    assert result['reading_recorded'] is True
    assert result['progress_enabled'] is False
    assert len(site.store.list_readings(site.alice['id'])['items']) == 1
    assert site.store.get_progress(site.alice['id'], book['documentId']) is None
    post_json(client, '/api/reader/progress/' + book['documentId'], progress_body(client, book), status=409)


def test_changed_or_missing_source_is_reported_without_opening_another_result(site):
    client = client_for(site)
    book = book_for(client)
    source = Path(book['path'])
    original = source.read_bytes()
    progress_path = '/api/reader/progress/' + book['documentId']
    post_json(client, '/api/reader/open', {'handle': book['openHandle']})
    post_json(client, progress_path, progress_body(client, book))
    try:
        source.write_bytes(original + b'An additional chapter changes the content version.\n')
        changed = client.get(progress_path).json
        assert changed['contentChanged'] is True
        assert changed['position']['charOffset'] == 23
        post_json(client, progress_path, progress_body(client, book, revision=1, sequence=2), status=409)
        source.unlink()
        # A stale result number must not be used as a fallback for a missing ID.
        client.get('/api/reader/book', {'document_id': book['documentId'], 'query': 'betatoken', 'resnum': 0}, status=404)
        client.get(book['url'], status=403)
    finally:
        source.write_bytes(original)


def test_legacy_import_returns_successful_paths_and_rejects_outside_sources(site):
    client = client_for(site)
    outside = site.root / 'private.txt'
    outside.write_text('This path is outside the shared library.', encoding='utf-8')
    payload = {'positions': [{'path': str(site.books / 'alpha.txt'), 'position': {'version': 1, 'format': 'txt', 'chunkIndex': 0, 'charOffset': 14}},
                             {'path': str(outside), 'position': {'version': 1, 'format': 'txt'}}],
               'preferences': {'font_size': 24, 'perpage': 40}, 'progress_epoch': identity(client)['settings']['progress_epoch'], 'overwrite': False}
    result = post_json(client, '/api/account/import', payload).json
    assert result['imported'] == [str(site.books / 'alpha.txt')]
    assert result['skipped'] == [str(outside)]
    assert result['preferences_imported'] is True
    book = book_for(client)
    progress = client.get('/api/reader/progress/' + book['documentId']).json
    assert progress['position']['charOffset'] == 14 and progress['origin'] == 'import'
    assert site.store.list_readings(site.alice['id'])['items'] == []
    assert identity(client)['settings']['preferences'] == {'perpage': 40}
    payload['positions'][0]['position']['charOffset'] = 99
    # Explicit import does not overwrite existing server progress by default.
    repeated = post_json(client, '/api/account/import', payload).json
    assert str(site.books / 'alpha.txt') in repeated['skipped']
    assert client.get('/api/reader/progress/' + book['documentId']).json['position']['charOffset'] == 14
    post_json(client, '/api/account/import', {'preferences': 'bad'}, status=400)
    post_json(client, '/api/account/import', {'overwrite': 'false'}, status=400)
    post_form(client, '/history/reading/clear', {'include_progress': '1'})
    post_json(client, '/api/account/import', payload, status=409)


def test_admin_settings_constraints_and_device_mappings_are_enforced_in_actual_requests(site):
    client = client_for(site)
    (site.config / 'recoll.conf').write_text(site.base_config + 'webui_nojsoncsv = 1\nwebui_maxperpage = 1\nwebui_nosettings = 1\n', encoding='utf-8')
    site.store.save_settings(site.alice['id'], preferences={'perpage': 0})
    result = client.get('/results', {'query': 'sharedgalaxy'})
    assert len(result.html.select('.search-result')) == 1
    client.get('/json', {'query': 'sharedgalaxy'}, status=403)
    client.get('/csv', {'query': 'sharedgalaxy'}, status=403)
    client.get('/set', {'perpage': 0}, status=405)
    post_form(client, '/set', {'perpage': 0}, status=403)
    # Personal history controls and account security remain available.
    profile = client.get('/account')
    assert not profile.html.select('input[name=font_size]')
    post_form(client, '/account/preferences', {'reading_history_enabled': '1', 'progress_sync_enabled': '1'}, status=302)
    settings = identity(client)['settings']
    assert not settings['search_history_enabled']
    assert settings['reading_history_enabled'] and settings['progress_sync_enabled']
    assert settings['preferences'] == {'perpage': 0}
    result = post_json(client, '/api/account/import', {'preferences': {'font_size': 24, 'perpage': 80}}).json
    assert not result['preferences_imported']
    assert identity(client)['settings']['preferences'] == {'perpage': 0}


def test_default_result_limit_is_500_and_users_can_raise_or_disable_it(site):
    client = client_for(site)
    settings = client.get('/settings')
    form = next(form for form in settings.forms.values() if form.action.endswith('/set'))
    assert form['maxresults'].value == '500'
    assert identity(client)['settings']['preferences'] == {}
    for limit in (1000, 0):
        post_form(client, '/set', {'maxresults': limit, 'perpage': 500})
        assert identity(client)['settings']['preferences']['maxresults'] == limit
        settings = client.get('/settings')
        form = next(form for form in settings.forms.values() if form.action.endswith('/set'))
        assert form['maxresults'].value == str(limit)
        result = client.get(search_for(client))
        assert found(result) == 3
        assert len(result.html.select('.search-result')) == 3


def test_result_limit_bounds_rendering_and_pagination(site):
    client = client_for(site)
    post_form(client, '/set', {'maxresults': 2, 'perpage': 500})
    target = search_for(client)
    result = client.get(target)
    assert found(result) == 2
    assert len(result.html.select('.search-result')) == 2
    assert len(client.get(changed_query(target, page=0)).html.select('.search-result')) == 2
    post_form(client, '/set', {'perpage': 1})
    target = search_for(client)
    assert len(client.get(target).html.select('.search-result')) == 1
    assert len(client.get(changed_query(target, page=2)).html.select('.search-result')) == 1
    assert len(client.get(changed_query(target, page=3)).html.select('.search-result')) == 0


def test_search_batch_keeps_valid_books_when_one_indexed_source_is_missing(site):
    client = client_for(site)
    site.store.save_settings(site.alice['id'], preferences={'perpage': 0})
    before = client.get(search_for(client))
    original_ids = {button['data-document-id'] for button in before.html.select('.shelf-toggle')}
    assert len(original_ids) == 3
    source = site.books / 'beta.txt'
    held = site.root / 'temporarily-unavailable.txt'
    source.rename(held)
    try:
        result = client.get(search_for(client))
        assert found(result) == 3
        assert len(result.html.select('.search-result')) == 3
        available_ids = {button['data-document-id'] for button in result.html.select('.shelf-toggle')}
        assert len(available_ids) == 2 and available_ids < original_ids
        assert '部分书架操作暂不可用' in result.text
    finally:
        held.rename(source)
    restored = client.get(search_for(client))
    assert {button['data-document-id'] for button in restored.html.select('.shelf-toggle')} == original_ids


def test_complete_settings_form_saves_types_and_device_mapping_without_cross_account_leaks(site):
    alice, bob = client_for(site), client_for(site, 'bob')
    page = alice.get('/settings')
    form = next(form for form in page.forms.values() if form.action.endswith('/set'))
    expected = {'perpage': 2, 'stem': 1, 'collapsedups': 1, 'context': 45,
                'maxchars': 750, 'maxresults': 99, 'dirdepth': 0}
    for key, value in expected.items():
        form[key] = str(value)
    form['timefmt'], form['title_link'], form['csvfields'] = '%Y-%m-%d', 'preview', 'filename title url'
    mount_name = 'mount_' + str(site.books)
    form[mount_name] = 'https://files.example.com/library'
    form.submit(status=303)
    saved = identity(alice)['settings']['preferences']
    for key, value in expected.items():
        assert saved[key] == value and isinstance(saved[key], int)
    assert saved['timefmt'] == '%Y-%m-%d'
    assert saved['csvfields'] == 'filename title url'
    own = alice.get('/settings')
    own_form = next(form for form in own.forms.values() if form.action.endswith('/set'))
    assert own_form['perpage'].value == '2'
    assert own_form[mount_name].value == 'https://files.example.com/library'
    assert len(alice.get('/results', {'query': 'sharedgalaxy'}).html.select('.search-result')) == 2
    # Copying device cookies cannot make Bob load Alice's settings or mappings.
    for key, value in alice.cookies.items():
        if key.startswith('mount_'):
            bob.set_cookie(key, value)
    other = bob.get('/settings')
    other_form = next(form for form in other.forms.values() if form.action.endswith('/set'))
    assert other_form['perpage'].value == '1'
    assert other_form[mount_name].value != 'https://files.example.com/library'
    assert identity(bob)['settings']['preferences'] == {}
    assert len(bob.get('/results', {'query': 'sharedgalaxy'}).html.select('.search-result')) == 1
    before = dict(identity(alice)['settings']['preferences'])
    post_form(alice, '/set', {'perpage': 3, mount_name: 'javascript:alert(1)'}, status=400)
    assert identity(alice)['settings']['preferences'] == before


def test_wsgi_mount_prefix_applies_to_forms_reader_resources_and_opensearch(site):
    client = client_for(site, prefix='/library')
    home = client.get('/')
    assert 'action="/library/search"' in home.text
    assert 'href="/library/bookshelf"' in home.text
    assert identity(client)['baseURL'] == '/library'
    target = search_for(client)
    assert urlsplit(target).path == '/library/results'
    # WebTest receives PATH_INFO; an actual WSGI host strips SCRIPT_NAME.
    response = client.get(target[len('/library'):])
    assert found(response) == 3
    book = book_for(client)
    assert book['url'].startswith('/library/api/reader/file/')
    assert book['manifestUrl'].startswith('/library/api/reader/txt/')
    assert client.get(book['url'][len('/library'):]).status_int == 200
    reader = client.get('/reader', {'document_id': book['documentId']})
    assert '"apiBase": "/library/api/reader"' in reader.text
    osd = client.get('/osd.xml')
    assert '/library/results?' in osd.text


def test_reader_default_title_action_has_a_stable_document_link(site):
    client = client_for(site)
    site.store.save_settings(site.alice['id'], preferences={'title_link': 'reader'})
    result = client.get('/results', {'query': 'alphatoken'})
    title = result.html.select_one('.search-result-title a')
    assert title is not None and title.text.strip()
    destination = urlsplit(title['href'])
    assert destination.path == '/reader'
    expected = book_for(client)['documentId']
    assert parse_qs(destination.query)['document_id'] == [expected]
    settings = client.get('/settings')
    form = next(form for form in settings.forms.values() if form.action.endswith('/set'))
    assert form['title_link'].value == 'reader'


@pytest.mark.parametrize('prefix', ['', '/library'])
@pytest.mark.parametrize('entry', ['title', 'book', 'folder'])
def test_result_reader_entries_return_to_the_original_search_page(site, prefix, entry):
    client = client_for(site, prefix=prefix)
    site.store.save_settings(site.alice['id'], preferences={'title_link': 'reader'})
    expression = 'sharedgalaxy OR 银河阅读'
    submitted = post_form(client, '/search', {
        'query': expression, 'sort': 'filename', 'ascending': '1',
        'before': '2100-01-01', 'after': '2000-01-01', 'dir': 'books',
        'highlight': '0', 'snippets': '0',
    }, status=303)
    target = changed_query(local_url(submitted.location), page=2)
    original_query = parse_qs(urlsplit(target).query)
    assert original_query['search_id'] and original_query['query'] == [expression]
    results = client.get(target[len(prefix):] if prefix else target)
    assert found(results) == 3
    assert len(results.html.select('.search-result')) == 1
    if entry == 'title':
        link = results.html.select_one('.search-result-title a')
    else:
        label = '继续阅读' if entry == 'book' else '阅读当前文件夹'
        link = next(link for link in results.html.select('.search-result-links a')
                    if link.text.strip() == label)
    destination = local_url(link['href'])
    assert urlsplit(destination).path == prefix + '/reader'
    parameters = parse_qs(urlsplit(destination).query)
    assert parameters['document_id']
    assert parameters['return_to'] == [target]
    if entry != 'title':
        assert parameters['mode'] == [entry]
    reader = client.get(destination[len(prefix):] if prefix else destination)
    back = reader.html.select_one('.reader-toolbar a[aria-label="返回搜索结果"]')
    assert back['href'] == target
    _, data = web_reader_data(client, reader)
    directory = data if entry == 'folder' else data['directory']
    assert directory['items'][directory['currentIndex']]['documentId'] == parameters['document_id'][0]
    returned = client.get(target[len(prefix):] if prefix else target)
    assert found(returned) == 3
    assert returned.html.select_one('input[name=query]')['value'] == expression
    assert len(history_rows(site)) == 1  # A return visit must not add a search event.


@pytest.mark.parametrize('prefix', ['', '/library'])
def test_reader_search_hits_are_separate_from_continue_reading(site, prefix):
    client = client_for(site, prefix=prefix)
    results = client.get('/results', params={'query': 'sharedgalaxy'})
    links = results.html.select('.search-result-links a')
    hit = next(link for link in links if link.text.strip() == '查看命中')
    resume = next(link for link in links if link.text.strip() == '继续阅读')
    assert all(link.text.strip() != '单独阅读此文件' for link in links)
    hit_query = parse_qs(urlsplit(hit['href']).query)
    assert hit_query['reader_search'] == ['sharedgalaxy']
    assert 'reader_search' not in parse_qs(urlsplit(resume['href']).query)
    destination = local_url(hit['href'])
    reader = client.get(destination[len(prefix):] if prefix else destination)
    config, data = web_reader_data(client, reader)
    directory = data['directory']
    assert directory['items'][directory['currentIndex']]['documentId'] == hit_query['document_id'][0]
    assert config['initialSearch']['query'] == 'sharedgalaxy'
    assert config['initialSearch']['terms'] == ['sharedgalaxy']
    assert 'reader_search' not in config['resultsQueryString']


def test_web_txt_directory_keeps_selected_book_and_its_own_progress(site, monkeypatch):
    client = client_for(site)
    root = site.books / 'web-txt-siblings'
    child = root / 'nested'
    child.mkdir(parents=True)
    (child / 'child.txt').write_text('Nested book')
    for name in ('A.txt', 'B.txt', '.hidden.txt', 'unsupported.bin'):
        (root / name).write_text(name + ' body')
    (root / 'nested-link.txt').symlink_to(child / 'child.txt')
    (root / 'hidden-link.txt').symlink_to(root / '.hidden.txt')
    (root / 'missing-link.txt').symlink_to(root / 'missing.txt')
    (root / 'outside-link.txt').symlink_to(site.books / 'alpha.txt')

    def open_file(name):
        url = client.get('/files/open', {'path': str(root / name)}, status=303).location
        return client.get(local_url(url))

    _, first_data = web_reader_data(client, open_file('A.txt'))
    first = first_data['book']
    folder = client.get('/api/reader/folder', {'document_id': first['documentId']}).json
    folder_first = folder['items'][folder['currentIndex']]
    assert folder_first['documentId'] == first['documentId']
    assert str(child / 'child.txt') in {item['path'] for item in folder['items']}
    post_json(client, '/api/reader/open', {'handle': folder_first['openHandle']})

    page = open_file('B.txt')
    _, data = web_reader_data(client, page)
    directory = data['directory']
    assert [item['name'] for item in directory['items']] == ['A.txt', 'B.txt']
    selected = directory['items'][directory['currentIndex']]
    assert selected['documentId'] == data['book']['documentId']
    assert selected['openHandle'] == data['book']['openHandle']
    assert client.get(selected['url']).text == 'B.txt body'
    native = client.get('/api/reader/book', {'document_id': selected['documentId']}).json
    assert set(native) == {'mode', 'book'}
    assert native['book']['documentId'] == selected['documentId']

    post_json(client, '/api/reader/open', {'handle': selected['openHandle']})
    position = progress_body(client, selected)
    post_json(client, '/api/reader/progress/' + selected['documentId'], position)
    reopened = client.get('/reader', {'document_id': selected['documentId'], 'mode': 'book'})
    _, data = web_reader_data(client, reopened)
    selected = data['directory']['items'][data['directory']['currentIndex']]
    receipt = post_json(client, '/api/reader/open', {'handle': selected['openHandle']}).json
    assert receipt['progress']['position'] == position['position']
    post_json(client, '/api/bookshelf/add', {'handle': selected['openHandle']})
    assert {entry['document_id'] for entry in site.store.list_bookshelf(site.alice['id'])['items']} == {
        selected['documentId']}
    resumed = client.get('/api/reader/folder', {'folder_id': folder['shelf']['documentId']}).json
    assert resumed['items'][resumed['currentIndex']]['documentId'] == first['documentId']

    monkeypatch.setattr(site.module, 'READER_FOLDER_SCAN_LIMIT', 1)
    _, data = web_reader_data(client, page)
    assert data['directory']['truncated'] is True
    assert [item['documentId'] for item in data['directory']['items']] == [selected['documentId']]


def test_web_txt_directory_preserves_indexed_sibling_metadata_and_refreshes_version(site):
    client = client_for(site)
    sibling = book_for(client, 'gammapulse')
    selected = book_for(client, 'betatoken')
    post_json(client, '/api/bookshelf/add', {'handle': sibling['openHandle']})
    sibling_id = sibling['documentId']
    original = site.store.get_document(sibling_id)
    assert original['title'] == 'Sandbox book' and original['rcludi']
    stat = os.stat(sibling['path'])
    os.utime(sibling['path'], ns=(stat.st_atime_ns, stat.st_mtime_ns + 2_000_000_000))
    try:
        page = client.get('/reader', {'document_id': selected['documentId']})
        _, data = web_reader_data(client, page)
        listed = next(item for item in data['directory']['items'] if item['documentId'] == sibling_id)
        assert listed['title'] == original['title'] and listed['onShelf']
        stored = site.store.get_document(sibling_id)
        for key in ('id', 'title', 'format', 'source_path', 'source_url', 'locator_key', 'ipath', 'rcludi'):
            assert stored[key] == original[key]
        assert listed['contentVersion'] == stored['content_version'] != original['content_version']
        assert site.store.list_bookshelf(site.alice['id'])['items'][0]['title'] == 'Sandbox book'
        assert site.store.list_readings(site.alice['id'])['items'] == []
        assert site.store.get_progress(site.alice['id'], sibling_id) is None
        assert 'gammapulse' in client.get(listed['url']).text
        post_json(client, '/api/reader/open', {'handle': listed['openHandle']})
        body = progress_body(client, listed)
        saved = post_json(client, '/api/reader/progress/' + sibling_id, body).json
        assert saved['position'] == body['position']
    finally:
        os.utime(sibling['path'], ns=(stat.st_atime_ns, stat.st_mtime_ns))


@pytest.mark.parametrize('locator', ['resnum', 'rcludi'])
def test_web_txt_directory_resolves_legacy_search_links(site, locator):
    client = client_for(site)
    expected = book_for(client, 'betatoken')['documentId']
    params = {'query': 'betatoken', 'mode': 'book', 'resnum': 0}
    if locator == 'rcludi':
        from recoll import recoll
        db = recoll.connect(confdir=str(site.config))
        query = db.query()
        query.execute('betatoken')
        params['rcludi'] = query.fetchone().rcludi
        params.pop('resnum')
        client.get('/api/reader/book', dict(params, rcludi='missing-udi', resnum=0), status=404)
    _, data = web_reader_data(client, client.get('/reader', params))
    directory = data['directory']
    assert directory['items'][directory['currentIndex']]['documentId'] == expected
    assert any(item['name'] == 'alpha.txt' for item in directory['items'])


@pytest.mark.parametrize('second_root', [False, True], ids=['single', 'adjacent'])
def test_web_txt_directory_for_file_topdirs_stays_inside_scope(site, second_root):
    config_file = site.config / 'recoll.conf'
    source = site.books / 'alpha.txt'
    neighbor = site.books / 'beta.txt'
    roots = f'{source} {neighbor}' if second_root else str(source)
    config_file.write_text(site.base_config.replace(f'topdirs = {site.books}', f'topdirs = {roots}'),
                           encoding='utf-8')
    client = client_for(site)
    _, data = web_reader_data(client, client.get('/reader', {'query': 'alphatoken', 'resnum': 0}))
    directory = data['directory']
    names = ['alpha.txt', 'beta.txt'] if second_root else ['alpha.txt']
    assert [item['name'] for item in directory['items']] == names
    assert directory['currentIndex'] == 0 and directory['truncated'] is False
    selected = directory['items'][0]
    assert client.get(selected['url']).body == source.read_bytes()
    if second_root:
        listed = directory['items'][1]
        assert client.get(listed['url']).body == neighbor.read_bytes()
        assert listed['documentId'] == book_for(client, 'betatoken')['documentId']
    client.get('/api/files', {'path': str(site.books)}, status=403)
    result = client.get('/results', {'query': 'alphatoken'}).html.select_one('.search-result')
    assert result.select_one('.app-folder-name').get_text() == site.books.name
    assert not result.select('a.app-folder-name, .search-result-url a')
    client.get('/shares/new', {'document_id': selected['documentId'], 'mode': 'folder'}, status=404)


def test_reader_hit_terms_prefer_actual_highlights_and_skip_metadata_and_negation(site):
    terms = site.module.reader_match_terms
    assert terms('<span class="search-result-highlight">universes</span>', 'universe') == ['universes']
    assert terms('<span class="search-result-highlight">银河 &amp; 星</span>', '银河') == ['银河 & 星']
    assert terms('', 'title:"Book Name" AND needle NOT excluded -minus') == ['needle']
    assert terms('', 'filename:manual*') == []


def test_reader_hit_terms_roundtrip_unicode_and_do_not_pollute_return_query(site):
    client = client_for(site)
    response = client.get('/reader', params=[('reader_search', '银河'), ('reader_term', '银河'), ('reader_term', '宇宙'), ('reader_page', '12')])
    script = next(script.text for script in response.html.select('script') if 'window.RECOLL_READER =' in script.text)
    config = json.loads(script.split('=', 1)[1].strip().rstrip(';'))
    assert config['initialSearch'] == {'query': '银河', 'terms': ['银河', '宇宙'], 'pageNumber': 12}
    assert config['resultsQueryString'] == ''


@pytest.mark.parametrize('prefix', ['', '/library'])
def test_reader_direct_link_returns_to_home_instead_of_empty_search(site, prefix):
    client = client_for(site, prefix=prefix)
    document = book_for(client)['documentId']
    for params in ({}, {'query': '', 'sort': 'filename'}, {'return_to': 'https://example.org/'}):
        reader = client.get('/reader', dict(params, document_id=document))
        back = reader.html.select_one('.reader-toolbar a[aria-label="返回每日推荐"]')
        assert back['href'] == prefix + '/'
    client.get('/')


@pytest.mark.parametrize('prefix', ['', '/library'])
def test_reader_legacy_search_link_retains_search_and_removes_reader_parameters(site, prefix):
    client = client_for(site, prefix=prefix)
    query = {
        'query': 'sharedgalaxy OR 银河阅读', 'sort': 'filename', 'ascending': '1',
        'page': '2', 'before': '2100-01-01', 'after': '2000-01-01',
        'dir': 'books', 'highlight': '0', 'snippets': '0',
    }
    reader = client.get('/reader', dict(query, mode='folder', resnum='1',
                                        document_id=book_for(client)['documentId']))
    back = reader.html.select_one('.reader-toolbar a[aria-label="返回搜索结果"]')
    destination = urlsplit(back['href'])
    assert destination.path == prefix + '/results'
    assert parse_qs(destination.query) == {key: [value] for key, value in query.items()}
    returned = client.get(local_url(back['href'])[len(prefix):] if prefix else local_url(back['href']))
    assert found(returned) == 3
    assert len(returned.html.select('.search-result')) == 1


@pytest.mark.parametrize('prefix', ['', '/library'])
def test_reader_rejects_external_or_mount_escaping_return_destinations(site, prefix):
    client = client_for(site, prefix=prefix)
    unsafe_targets = [
        'https://evil.example/results?query=private', '//evil.example/results',
        '/%2Fevil.example/results', '/\\evil.example/results',
    ]
    if prefix:
        unsafe_targets += ['/results?query=private', '/library/../outside']
    for target in unsafe_targets:
        reader = client.get('/reader', {'query': 'alphatoken', 'resnum': '0',
                                        'mode': 'book', 'return_to': target})
        back = reader.html.select_one('.reader-toolbar a[aria-label="返回搜索结果"]')
        destination = urlsplit(back['href'])
        assert not destination.scheme and not destination.netloc
        assert destination.path in (prefix + '/', prefix + '/results')
        assert 'return_to' not in parse_qs(destination.query)


def test_page_zero_cannot_bypass_administrator_page_limit_but_exports_stay_complete(site):
    client = client_for(site)
    (site.config / 'recoll.conf').write_text(site.base_config + 'webui_maxperpage = 1\n', encoding='utf-8')
    site.store.save_settings(site.alice['id'], preferences={'perpage': 0})
    result = client.get('/results', {'query': 'sharedgalaxy', 'page': 0})
    assert found(result) == 3
    assert len(result.html.select('.search-result')) == 1
    exported = client.get('/json', {'query': 'sharedgalaxy', 'page': 0}).json
    assert len(exported['results']) == 3
    csv_result = client.get('/csv', {'query': 'sharedgalaxy'})
    assert len(list(csv.reader(io.StringIO(csv_result.text)))) == 4  # Header plus all documents.


def test_utf8_search_round_trips_through_post_redirect_history_and_replay(site):
    client = client_for(site)
    expression = 'extensionlessreadme OR 银河阅读'
    target = search_for(client, expression)
    assert parse_qs(urlsplit(target).query)['query'] == [expression]
    result = client.get(target)
    assert found(result) >= 1
    assert result.html.select_one('input[name=query]')['value'] == expression
    assert history_rows(site)[0]['query']['query'] == expression
    history = client.get('/history')
    replay = next(form for form in history.forms.values() if form.action.endswith('/search'))
    repeated = local_url(replay.submit(status=303).location)
    assert parse_qs(urlsplit(repeated).query)['query'] == [expression]
    assert found(client.get(repeated)) >= 1
    assert len(history_rows(site)) == 2
    client.get('/results?query=%FF', status=400)


def test_utf8_settings_and_account_display_names_are_preserved(site):
    client = client_for(site)
    post_form(client, '/set', {'timefmt': '日期 %Y-%m-%d',
                             'mount_' + str(site.books): 'https://files.example.com/文档'})
    assert identity(client)['settings']['preferences']['timefmt'] == '日期 %Y-%m-%d'
    settings = client.get('/settings')
    form = next(form for form in settings.forms.values() if form.action.endswith('/set'))
    assert form['timefmt'].value == '日期 %Y-%m-%d'
    assert form['mount_' + str(site.books)].value == 'https://files.example.com/文档'
    post_form(client, '/admin/users', {'username': 'reader-cn', 'display_name': '中文读者',
                                             'password': '中文密码足够长足够长用于集成验证！', 'role': 'member'}, status=302)
    created = next(user for user in site.store.list_users() if user['username'] == 'reader-cn')
    assert created['display_name'] == '中文读者'


def test_native_txt_search_pages_share_whole_book_progress_and_resolve_old_ids(continuity_site):
    site = continuity_site
    from recoll import recoll
    client = client_for(site)
    db = recoll.connect(confdir=str(site.config))
    query = db.query()
    query.execute('pagedcontinuitytoken')
    pages = list(query)
    assert len(pages) >= 2
    assert any(str(doc.ipath).isdigit() for doc in pages)
    refs = [site.module.appdata.register_doc(doc) for doc in pages]
    assert len({ref['id'] for ref in refs}) == 1
    assert refs[0]['ipath'] == ''
    results = client.get('/results', {'query': 'pagedcontinuitytoken'})
    folder_link = next(link for link in results.html.select('.search-result-links a') if link.get_text() == '阅读当前文件夹')
    folder_params = parse_qs(urlsplit(folder_link['href']).query)
    assert folder_params['document_id'] == [refs[0]['id']]
    assert folder_params['mode'] == ['folder']
    resume = next(link for link in results.html.select('.search-result-links a') if link.get_text() == '继续阅读')
    assert parse_qs(urlsplit(resume['href']).query)['document_id'] == [refs[0]['id']]
    folder = client.get('/api/reader/folder', {'document_id': refs[0]['id']}).json
    current = folder['items'][folder['currentIndex']]
    assert current['documentId'] == refs[0]['id']
    book = book_for(client, 'pagedcontinuitytoken')
    assert book['documentId'] == refs[0]['id']
    assert book['progressSupported'] is True
    payload = site.module.read_reader_token(book['token'])
    assert payload['document_id'] == book['documentId']
    post_json(client, '/api/reader/open', {'handle': book['openHandle']})
    position = progress_body(client, book)
    position['position'] = {'chunkIndex': 0, 'chunkProgressRatio': .58}
    post_json(client, '/api/reader/progress/' + book['documentId'], position)
    source = next(doc for doc in pages if str(doc.ipath).isdigit())
    old = site.store.register_document(
        refs[0]['library_key'], refs[0]['source_url'], refs[0]['source_path'],
        ipath=source.ipath, format='txt', title='Old search page', content_version=book['contentVersion'])
    assert old['id'] != book['documentId']
    old_position = {'chunkIndex': 0, 'chunkProgressRatio': .1}
    settings = identity(client)['settings']
    site.store.open_reading(site.alice['id'], old['id'], settings['reading_epoch'], settings['progress_epoch'])
    site.store.save_progress(site.alice['id'], old['id'], old_position, 0, 'old-tab', 1,
                             identity(client)['settings']['progress_epoch'], book['contentVersion'])
    reopened = client.get('/api/reader/book', {'document_id': old['id']}).json['book']
    assert reopened['documentId'] == book['documentId']
    assert client.get('/api/reader/progress/' + old['id']).json['position'] == position['position']
    assert site.store.get_progress(site.alice['id'], old['id'])['position'] == old_position
    assert client.get('/api/reader/progress/' + book['documentId']).json['position'] == position['position']


def test_numeric_container_members_never_alias_a_parent_or_each_other(continuity_site):
    site = continuity_site
    client = client_for(site)
    # Numeric ipaths in a container are member IDs, not textfilepagekbs offsets.
    archive = site.books / 'members.zip'
    import zipfile
    with zipfile.ZipFile(archive, 'w') as output:
        output.writestr('one.txt', 'one')
        output.writestr('two.txt', 'two')
    try:
        refs = [site.module.appdata.register_doc(SimpleNamespace(
            url=archive.as_uri(), filename=f'{name}.txt', mtype='text/plain', ipath=str(index)))
                for index, name in [(1, 'one'), (2, 'two')]]
        parent = site.module.appdata.register_path(str(archive), format='zip')
        assert len({ref['id'] for ref in refs} | {parent['id']}) == 3
        for ref in refs:
            client.get('/api/reader/progress/' + ref['id'], status=400)
            assert site.store.get_document(ref['id'])['ipath'] == ref['ipath']
            assert site.store.get_progress(site.alice['id'], ref['id']) is None
        assert site.store.get_document(parent['id'])['ipath'] == ''
    finally:
        archive.unlink()


def test_real_container_members_use_correct_read_only_extracted_preview(continuity_site):
    site = continuity_site
    client = client_for(site)
    first = book_for(client, 'memberoneuniquetoken')
    second = book_for(client, 'membertwouniquetoken')
    assert first['documentId'] != second['documentId']
    for book, own, other in [(first, 'memberoneuniquetoken', 'membertwouniquetoken'),
                             (second, 'membertwouniquetoken', 'memberoneuniquetoken')]:
        assert book['progressSupported'] is False
        assert book['readOnlyPreview'] is True
        assert book['format'] == 'html'
        assert '/preview/' in book['url']
        assert 'token' not in book
        text = client.get(book['url']).text
        assert own in text
        assert other not in text
        assert not text.startswith('PK')
        assert site.store.get_progress(site.alice['id'], book['documentId']) is None
    assert '<literal>' in client.get(first['url']).text
    _, data = web_reader_data(client, client.get('/reader', {'query': 'pagedcontinuitytoken', 'resnum': 0}))
    assert [item['documentId'] for item in data['directory']['items']] == [data['book']['documentId']]
