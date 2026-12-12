"""Shared read totals, scope and persistence through ordinary request handlers."""
from concurrent.futures import ThreadPoolExecutor
import os
import re
import shutil
import sqlite3
import time
from types import SimpleNamespace
from urllib.parse import parse_qs, urlsplit
from uuid import uuid4

import pytest
from webtest import TestApp

import accounts
from test_webui_integration import client_for, identity, post_json, recoll_index, site


def rows(client, kind='files', period='all'):
    result = client.get('/leaderboard', dict(kind=kind, period=period))
    entries = re.findall(
        r'<strong>([^<]+)</strong>(?:\s*<small>([^<]+)</small>)?\s*</a>\s*'
        r'<span class="leaderboard-count">(\d+) 次</span>', result.text)
    return [(name, location, int(reads)) for name, location, reads in entries]


def add_file(site, client, relative):
    path = site.books / relative
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text('A chapter in the temporary library.', encoding='utf-8')
    opened = client.get('/files/open', dict(path=str(path)), status=303)
    document_id = parse_qs(urlsplit(opened.location).query)['document_id'][0]
    return site.store.get_document(document_id)


def test_rolling_windows_count_only_direct_non_root_folders_before_limiting(site, monkeypatch):
    nested = site.books / 'series'
    nested.mkdir()
    (site.config / 'recoll.conf').write_text(
        site.base_config + f'topdirs = {site.books} {nested}\n', encoding='utf-8')
    client = client_for(site, prefix='/library')
    first = add_file(site, client, 'series/left/same.txt')
    second = add_file(site, client, 'series-old/left/same.txt')
    parent_book = add_file(site, client, 'series-old/standalone.txt')
    direct = add_file(site, client, 'root.txt')
    hidden_path = site.books / '.private/hidden.txt'
    hidden_path.parent.mkdir()
    hidden_path.write_text('Hidden content.', encoding='utf-8')
    hidden = site.store.register_document(first['library_key'], hidden_path.as_uri(),
                                          str(hidden_path), format='txt')
    missing = add_file(site, client, 'gone.txt')
    old = add_file(site, client, 'series/left/old.txt')
    (site.books / 'gone.txt').unlink()
    assert '这个时段暂无上榜记录。' in client.get('/leaderboard').text

    now = time.time()
    clock = SimpleNamespace(time=lambda: now)
    monkeypatch.setattr(accounts, 'time', clock)
    for doc, age in [(first, 0), (first, 1), (first, accounts.DAY),
                     (second, 0), (second, 7 * accounts.DAY), (second, 7 * accounts.DAY + 1),
                     (parent_book, 0), (direct, 0), (direct, 1), (old, 7 * accounts.DAY + 1),
                     (hidden, 0), (hidden, 1), (missing, 0), (missing, 1)]:
        clock.time = lambda age=age: now - age
        site.store.record_reading_open(doc['id'], uuid4().hex)
    clock.time = lambda: now

    base = site.books.name
    assert rows(client, 'files', 'all') == [
        ('same.txt', base + '/series-old/left', 3), ('same.txt', 'series/left', 3),
        ('root.txt', base, 2)]
    assert rows(client, 'files', 'day') == [
        ('same.txt', 'series/left', 3), ('root.txt', base, 2)]
    assert rows(client, 'files', 'week') == [
        ('same.txt', 'series/left', 3), ('root.txt', base, 2),
        ('same.txt', base + '/series-old/left', 2)]
    today = client.get('/api/today').json
    ranked = sorted((item['sources']['leaderboard'], item['document_id'], item['reads'])
                    for item in today['items'] if 'leaderboard' in item['sources'])
    assert ranked == [(1, first['id'], 3), (2, direct['id'], 2), (3, second['id'], 2)]
    assert rows(client, 'folders', 'all') == [
        ('left', 'series/left', 4), ('left', base + '/series-old/left', 3)]
    assert rows(client, 'folders', 'day') == [('left', 'series/left', 3)]
    assert rows(client, 'folders', 'week') == [
        ('left', 'series/left', 3), ('left', base + '/series-old/left', 2)]

    monkeypatch.setattr(site.module, 'LEADERBOARD_LIMIT', 1)
    assert len(rows(client)) == 1
    assert rows(client, 'folders') == [('left', 'series/left', 4)]
    client.get('/files', dict(path=str(nested)))
    client.get('/api/files', dict(path=str(nested)))
    assert rows(client, 'folders') == [('left', 'series/left', 4)]


def test_folders_sum_single_reads_before_applying_threshold(site):
    client = client_for(site, prefix='/library')
    for relative in ('series/first.txt', 'series/second.txt', 'other/only.txt'):
        document = add_file(site, client, relative)
        site.store.record_reading_open(document['id'], uuid4().hex)

    assert rows(client) == []
    assert '这个时段暂无上榜记录。' in client.get('/leaderboard', {'kind': 'files'}).text
    assert rows(client, 'folders') == [('series', site.books.name + '/series', 2)]


def test_both_leaderboards_limit_sorted_results_to_thirty(site):
    client = client_for(site, prefix='/library')
    entries = [(f'folder-{index:02}', f'book-{index:02}.txt', 2) for index in range(30)]
    most_read = ('folder-30', 'book-30.txt', 3)
    for folder, book, reads in [most_read, *reversed(entries)]:
        document = add_file(site, client, f'{folder}/{book}')
        for _ in range(reads):
            site.store.record_reading_open(document['id'], uuid4().hex)

    expected = [most_read, *entries[:29]]
    assert rows(client) == [(book, f'{site.books.name}/{folder}', reads)
                            for folder, book, reads in expected]
    assert rows(client, 'folders') == [(folder, f'{site.books.name}/{folder}', reads)
                                       for folder, _, reads in expected]


@pytest.mark.parametrize('include_parent', [False, True])
def test_file_root_does_not_rank_its_parent(site, include_parent):
    relative = 'file-root-parent/standalone.txt'
    path = site.books / relative
    roots = [path, path.parent, site.books] if include_parent else [path]
    (site.config / 'recoll.conf').write_text(
        site.base_config + 'topdirs = ' + ' '.join(map(str, roots)) + '\n', encoding='utf-8')
    client = client_for(site, prefix='/library')
    document = add_file(site, client, relative)
    book = client.get('/api/reader/book', dict(document_id=document['id'])).json['book']
    for _ in range(2):
        post_json(client, '/api/reader/open', {'handle': book['openHandle'], 'read_id': uuid4().hex})

    assert rows(client) == [(path.name, path.parent.name if include_parent else '', 2)]
    assert rows(client, 'folders') == []
    if not include_parent:
        assert path.parent.name not in client.get('/leaderboard', {'kind': 'files'}).text
        client.get('/api/files', dict(path=str(path.parent)), status=403)


def test_shared_receipts_keep_history_private_and_respect_scope(site):
    alice = client_for(site, prefix='/library')
    bob = client_for(site, 'bob', prefix='/library')
    document = add_file(site, alice, 'series/sample.txt')
    anonymous = TestApp(site.app, extra_environ={'SCRIPT_NAME': '/library'})
    route = '/api/leaderboard/open'
    body = {'document_id': document['id'], 'read_id': uuid4().hex}
    assert urlsplit(anonymous.get('/leaderboard', status=302).location).path == '/library/login'
    anonymous.post_json(route, body, status=401)
    alice.post_json(route, body, status=403)
    post_json(alice, route, dict(body, document_id=uuid4().hex), status=404)

    book = alice.get('/api/reader/book', dict(document_id=document['id'])).json['book']
    first_open = {'handle': book['openHandle'], 'read_id': uuid4().hex}
    assert post_json(alice, '/api/reader/open', first_open).json['reading_recorded']
    assert len(site.store.list_readings(site.alice['id'])['items']) == 1
    assert site.store.list_readings(site.bob['id'])['items'] == []

    site.store.delete_reading(site.alice['id'])
    site.store.save_settings(site.alice['id'], flags={
        'reading_history_enabled': False, 'progress_sync_enabled': False,
    })
    book = alice.get('/api/reader/book', dict(document_id=document['id'])).json['book']
    opened = {'handle': book['openHandle'], 'read_id': uuid4().hex}
    assert not post_json(alice, '/api/reader/open', opened).json['reading_recorded']
    assert not post_json(alice, '/api/reader/open', opened).json['reading_recorded']
    post_json(bob, '/api/reader/open', opened, status=403)
    post_json(alice, '/api/reader/open', {'handle': book['openHandle']})
    assert post_json(bob, route, body).json == {'ok': True}
    assert post_json(bob, route, body).json == {'ok': True}
    assert rows(alice) == rows(bob) == [('sample.txt', site.books.name + '/series', 3)]
    assert rows(alice, 'folders') == rows(bob, 'folders') == [('series', site.books.name + '/series', 3)]
    alice_id = identity(alice)['user']['id']
    for kind in ('files', 'folders'):
        page = bob.get('/leaderboard', {'kind': kind, 'user_id': alice_id})
        assert 'no-store' in page.headers['Cache-Control']
        assert '/library/leaderboard?' in page.text
        assert page.html.select_one('.leaderboard-count').get_text() == '3 次'
        for private_value in (alice_id, first_open['read_id'], opened['read_id'], body['read_id']):
            assert private_value not in page.text
        assert 'alice' not in page.text

    elsewhere = site.root / 'other'
    elsewhere.mkdir()
    (site.config / 'recoll.conf').write_text(
        site.base_config + f'topdirs = {elsewhere}\n', encoding='utf-8')
    post_json(bob, route, dict(body, read_id=uuid4().hex), status=404)
    assert rows(bob) == []
    assert not any('leaderboard' in item['sources'] for item in bob.get('/api/today').json['items'])


def test_existing_database_replays_cleanup_and_restore(tmp_path, monkeypatch):
    database = tmp_path / 'app.sqlite3'
    store = accounts.Store(database)
    store.initialize()
    with sqlite3.connect(database) as connection:
        connection.execute('DROP TABLE reading_opens')
    scope = 'original-library'
    doc = store.register_document(scope, 'file:///source.txt', '/source.txt', format='txt')
    read_id = uuid4().hex
    with ThreadPoolExecutor(max_workers=4) as pool:
        list(pool.map(lambda _: store.record_reading_open(doc['id'], read_id), range(8)))
    assert store.reading_open_counts(scope)[0]['reads'] == 1

    now = time.time()
    monkeypatch.setattr(accounts, 'time', SimpleNamespace(time=lambda: now + 400 * accounts.DAY))
    store.cleanup()
    assert store.reading_open_counts(scope, days=7) == []
    assert store.reading_open_counts(scope)[0]['reads'] == 1
    backup = store.backup(tmp_path / 'backup.sqlite3')
    store.record_reading_open(doc['id'], uuid4().hex)
    store.restore(backup)
    assert store.reading_open_counts(scope)[0]['reads'] == 1
    with sqlite3.connect(database) as connection:
        assert [column[1] for column in connection.execute('PRAGMA table_info(reading_opens)')] == [
            'id', 'document_id', 'opened_at']


def test_browser_navigation_and_reflow_count_only_real_opens(site):
    chromium = os.environ.get('RECOLL_TEST_CHROMIUM') or shutil.which('chromium')
    if not chromium:
        pytest.skip('Chromium is required')
    playwright = pytest.importorskip('playwright.sync_api')
    from test_app_experience_browser import route_site

    prefix = '/library'
    origin = 'http://recoll.test' + prefix
    client = client_for(site, prefix=prefix)
    first = add_file(site, client, 'browser-test/one.txt')
    add_file(site, client, 'browser-test/two.txt')
    with playwright.sync_playwright() as driver:
        browser = driver.chromium.launch(headless=True, executable_path=chromium, args=['--no-sandbox'])
        page = browser.new_page(viewport={'width': 1120, 'height': 800})
        route_site(page, client)
        page.goto(origin + '/files')
        page.get_by_label('站点导航', exact=True).click()
        page.get_by_role('navigation', name='主要导航').get_by_role('link', name='排行榜').click()
        page.get_by_text('这个时段暂无上榜记录。').wait_for()
        kinds = page.get_by_role('navigation', name='榜单类型')
        folders_link = kinds.get_by_role('link', name='文件夹', exact=True)
        files_link = kinds.get_by_role('link', name='文件', exact=True)
        week_link = page.get_by_role('link', name='七日榜', exact=True)
        day_link = page.get_by_role('link', name='一日榜', exact=True)
        assert kinds.get_by_role('link').all_text_contents() == ['文件夹', '文件']
        assert folders_link.get_attribute('aria-current') == 'page'
        assert page.get_by_role('link', name='总榜', exact=True).get_attribute('aria-current') == 'page'

        folder_reader = origin + '/reader?mode=folder&document_id=' + first['id']
        with page.expect_response('**/api/reader/open'):
            page.goto(folder_reader)
        rendered = page.locator('#page-area[data-opened-document]')
        rendered.wait_for()
        assert rows(client) == []
        counts = site.store.reading_open_counts(first['library_key'])
        assert [(doc['id'], doc['reads']) for doc in counts] == [(first['id'], 1)]

        # Changing device input mode triggers openIndex for the current book.
        page.evaluate("Object.defineProperty(navigator, 'maxTouchPoints', {value: 1})")
        with page.expect_response('**/api/reader/progress/' + first['id']):
            page.set_viewport_size({'width': 380, 'height': 760})
        rendered.wait_for()
        counts = site.store.reading_open_counts(first['library_key'])
        assert [(doc['id'], doc['reads']) for doc in counts] == [(first['id'], 1)]

        with page.expect_response('**/api/reader/open'):
            page.locator('#reader-next-book').click()
        with page.expect_response('**/api/reader/open'):
            page.locator('#reader-prev-book').click()
        assert rows(client) == [('one.txt', site.books.name + '/browser-test', 2)]

        page.goto(origin + '/leaderboard')
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        folder_list = page.get_by_role('list', name='阅读次数排名')
        assert folder_list.get_by_role('listitem').count() == 1
        folder_list.get_by_role('link', name='browser-test', exact=False).click()
        page.wait_for_url('**/files?path=*')
        assert rows(client, 'folders', 'day')[0][2] == 3

        page.goto(origin + '/leaderboard')
        week_link.click()
        assert folders_link.get_attribute('aria-current') == 'page'
        files_link.click()
        assert week_link.get_attribute('aria-current') == 'page'
        day_link.click()
        assert files_link.get_attribute('aria-current') == 'page'
        assert day_link.get_attribute('aria-current') == 'page'
        with page.expect_response('**/api/reader/open'):
            page.get_by_role('link', name='one.txt', exact=False).click()
        assert rows(client)[0][2] == 3
        browser.close()
