"""Shared click and favorite totals, scope and persistence through ordinary request handlers."""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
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


def rows(client, kind=None, period='all', **filters):
    if kind:
        filters['kind'] = kind  # Old file/folder bookmarks still open the combined ranking.
    result = client.get('/leaderboard', dict(period=period, **filters))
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


def test_today_readers_reset_at_four_and_ignore_replayed_receipts(site, monkeypatch):
    doc = add_file(site, client_for(site, prefix='/library'), 'today.txt')
    scope = doc['library_key']
    boundary = 20000 * accounts.DAY + 20 * 3600
    now = boundary - 1
    monkeypatch.setattr(accounts, 'time', SimpleNamespace(time=lambda: now))
    receipt = uuid4().hex
    site.store.record_reading_open(doc['id'], receipt, site.alice['id'])
    assert site.store.today_reader_count(scope) == 1
    assert site.store.today_reader_count('other') == 0
    now = boundary
    site.store.record_reading_open(doc['id'], receipt, site.alice['id'])
    assert site.store.today_reader_count(scope) == 0
    site.store.record_reading_open(doc['id'], uuid4().hex, site.alice['id'])
    assert site.store.today_reader_count(scope) == 1


def test_reading_days_count_only_direct_non_root_folders_before_limiting(site, monkeypatch):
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

    now = datetime.fromisoformat('2026-01-01T04:00:01+08:00').timestamp()
    week_age = 6 * accounts.DAY + 1
    clock = SimpleNamespace(time=lambda: now)
    monkeypatch.setattr(accounts, 'time', clock)
    for doc, age in [(first, 0), (first, 1), (first, 2),
                     (second, 0), (second, week_age), (second, week_age + 1),
                     (parent_book, 0), (direct, 0), (direct, 1), (old, 7 * accounts.DAY + 1),
                     (hidden, 0), (hidden, 1), (missing, 0), (missing, 1)]:
        clock.time = lambda age=age: now - age
        site.store.record_reading_open(doc['id'], uuid4().hex)
    clock.time = lambda: now

    base = site.books.name
    assert rows(client) == [
        ('left', 'series/left', 4), ('same.txt', base + '/series-old/left', 3), ('root.txt', base, 2)]
    assert rows(client, 'files', 'day') == [('left', 'series/left', 2), ('root.txt', base, 2)]
    assert rows(client, 'folders', 'week') == [
        ('left', 'series/left', 3), ('root.txt', base, 2), ('same.txt', base + '/series-old/left', 2)]
    today = client.get('/api/today').json
    ranked = sorted((item['sources']['leaderboard'], item['document_id'], item['reads'])
                    for item in today['items'] if 'leaderboard' in item['sources'])
    assert ranked == [(1, first['id'], 3), (2, direct['id'], 2), (3, second['id'], 2)]
    monkeypatch.setattr(site.module, 'LEADERBOARD_LIMIT', 1)
    assert len(rows(client)) == 1
    assert rows(client, 'folders') == [('left', 'series/left', 4)]
    client.get('/files', dict(path=str(nested)))
    client.get('/api/files', dict(path=str(nested)))
    assert rows(client, 'folders') == [('left', 'series/left', 4)]


def test_folders_sum_single_reads_before_applying_threshold(site):
    client = client_for(site, prefix='/library')
    for relative in ('chapters/first.txt', 'chapters/second.txt', 'other/only.txt'):
        document = add_file(site, client, relative)
        site.store.record_reading_open(document['id'], uuid4().hex)

    assert rows(client, 'folders') == [('chapters', site.books.name + '/chapters', 2)]


def test_favorites_count_successful_online_additions_only(site):
    alice = client_for(site, prefix='/library')
    bob = client_for(site, 'bob', prefix='/library')
    doc = add_file(site, alice, 'favorite.txt')
    params = {'document_id': doc['id']}
    book = alice.get('/api/reader/book', params).json['book']
    other = bob.get('/api/reader/book', params).json['book']
    alice.get(book['url'].removeprefix('/library'))
    post_json(bob, '/api/bookshelf/add', {'handle': book['openHandle']}, status=403)
    for _ in range(2):
        post_json(alice, '/api/bookshelf/add', {'handle': book['openHandle']})
    assert rows(alice, metric='favorites') == []
    post_json(bob, '/api/bookshelf/add', {'handle': other['openHandle']})
    post_json(alice, '/api/bookshelf/remove', params)
    expected = [('favorite.txt', site.books.name, 2)]
    assert rows(alice, metric='favorites') == rows(bob, metric='favorites') == expected
    page = bob.get('/leaderboard', {'metric': 'favorites', 'user_id': site.alice['id']})
    assert 'no-store' in page.headers['Cache-Control']
    assert 'alice' not in page.text and site.alice['id'] not in page.text
    post_json(alice, '/api/bookshelf/add', {'handle': book['openHandle']})
    assert rows(alice, metric='favorites') == [('favorite.txt', site.books.name, 3)]
    assert rows(alice) == []
    today = alice.get('/api/today').json
    assert today['reader_count'] == 0 and not any('leaderboard' in item['sources'] for item in today['items'])
    alice.get('/leaderboard', {'metric': 'unknown'}, status=400)
    (site.books / 'favorite.txt').unlink()
    assert rows(bob, metric='favorites') == []


def test_folder_favorites_count_once_and_merge_only_with_grouped_chapters(site, monkeypatch):
    client = client_for(site)
    first = add_file(site, client, 'volumes/first.txt')
    second = add_file(site, client, 'volumes/second.txt')
    root_book = add_file(site, client, 'at-root.txt')
    root = client.get('/api/reader/folder', {'document_id': root_book['id']}).json['shelf']
    for user in (site.alice, site.bob):
        site.store.add_to_shelf(user['id'], root['documentId'])
    folder = client.get('/api/reader/folder', {'document_id': first['id']}).json
    for entry in [folder['shelf'], *folder['items']]:
        post_json(client, '/api/bookshelf/add', {'handle': entry['openHandle']})
    assert rows(client, metric='favorites') == []
    site.store.add_to_shelf(site.alice['id'], second['id'])
    location = site.books.name + '/volumes'
    assert rows(client, metric='favorites') == [('volumes', location, 2)]
    monkeypatch.setitem(site.module.LEADERBOARD_DIRS, str(site.books / 'volumes'), 'files')
    assert rows(client, metric='favorites') == []
    site.store.add_to_shelf(site.bob['id'], folder['shelf']['documentId'])
    assert rows(client, metric='favorites') == [('volumes', location, 2)]
    site.store.add_to_shelf(site.bob['id'], second['id'])
    assert rows(client, metric='favorites') == [('second.txt', location, 2), ('volumes', location, 2)]
    monkeypatch.delitem(site.module.LEADERBOARD_DIRS, str(site.books / 'volumes'))
    assert rows(client, metric='favorites') == [('volumes', location, 4)]


def test_favorite_days_backfill_once_and_survive_shelf_removal_and_cleanup(site, monkeypatch):
    client = client_for(site)
    alice, bob = site.alice['id'], site.bob['id']
    start = datetime.fromisoformat('2026-01-01T04:00:00+08:00').timestamp()
    week = start - 6 * accounts.DAY
    now = start - 1
    monkeypatch.setattr(accounts, 'time', SimpleNamespace(time=lambda: now))
    doc = add_file(site, client, 'old-shelf.txt')
    with sqlite3.connect(site.store.path) as connection:
        connection.execute('DROP TABLE bookshelf_additions')
        connection.executemany('INSERT INTO bookshelf VALUES (?,?,?,?)', [
            (alice, doc['id'], week - 1, start), (bob, doc['id'], week, start)])
    backup = site.store.backup(site.root / 'before-favorites.sqlite3')
    site.store.remove_from_shelf(alice, doc['id'])
    site.store.add_to_shelf(alice, doc['id'])
    for user in (alice, bob):
        site.store.remove_from_shelf(user, doc['id'])
    now = start
    with ThreadPoolExecutor(max_workers=4) as pool:
        list(pool.map(lambda uid: accounts.Store(site.store.path).add_to_shelf(uid, doc['id']), [alice, bob] * 3))
    for period, count in [('day', 2), ('week', 4), ('all', 5)]:
        assert rows(client, period=period, metric='favorites') == [('old-shelf.txt', site.books.name, count)]
    for user in (alice, bob):
        site.store.remove_from_shelf(user, doc['id'])
    now += 400 * accounts.DAY
    site.store.cleanup()
    assert site.store.bookshelf_add_counts(doc['library_key'], days=7) == []
    assert site.store.bookshelf_add_counts(doc['library_key'])[0]['favorites'] == 5
    assert site.store.bookshelf_add_counts('other') == []
    site.store.restore(backup)
    site.store.update_user(alice, bob, 'delete')
    assert site.store.bookshelf_add_counts(doc['library_key'])[0]['favorites'] == 2


def test_novel_leaderboard_limit_sorted_results_to_thirty(site):
    client = client_for(site, prefix='/library')
    entries = [(f'folder-{index:02}', f'book-{index:02}.txt', 2) for index in range(30)]
    most_read = ('folder-30', 'book-30.txt', 3)
    for folder, book, reads in [most_read, *reversed(entries)]:
        document = add_file(site, client, f'{folder}/{book}')
        for _ in range(reads):
            site.store.record_reading_open(document['id'], uuid4().hex)
        for user in (site.alice, site.bob):
            site.store.add_to_shelf(user['id'], document['id'])
        if reads == 3:
            site.store.remove_from_shelf(site.bob['id'], document['id'])
            site.store.add_to_shelf(site.bob['id'], document['id'])

    expected = [most_read, *entries[:29]]
    assert rows(client) == rows(client, metric='favorites') == [
        (book, f'{site.books.name}/{folder}', reads) for folder, book, reads in expected]


def test_resource_subtrees_mixed_directories_and_overrides(site, monkeypatch):
    client = client_for(site, prefix='/library')
    for name in ('one.txt', 'two.txt'):
        doc = add_file(site, client, 'novel/' + name)
        for _ in range(2):
            site.store.record_reading_open(doc['id'], uuid4().hex)
    folder = site.books / 'novel'
    images = folder / 'images'
    images.mkdir()
    (images / 'cover.jpg').touch()
    site.store.record_reading_open(doc['id'], uuid4().hex)
    location = site.books.name + '/novel'
    combined = [('novel', location, 5)]
    separate = [('two.txt', location, 3), ('one.txt', location, 2)]
    assert rows(client) == combined
    ranked = [item for item in client.get('/api/today').json['items'] if 'leaderboard' in item['sources']]
    assert [(item['title'], item['reads'], item['document_id']) for item in ranked] == [('novel', 5, doc['id'])]
    monkeypatch.setitem(site.module.LEADERBOARD_DIRS, str(folder), 'files')
    assert rows(client) == separate
    monkeypatch.delitem(site.module.LEADERBOARD_DIRS, str(folder))
    add_file(site, client, 'novel/sub/deep/unread.txt')
    assert rows(client) == separate
    monkeypatch.setitem(site.module.LEADERBOARD_DIRS, str(folder), 'folder')
    assert rows(client) == combined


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
    assert rows(client, 'folders') == rows(client)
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
    assert alice.get('/api/today').json['reader_count'] == 0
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
    for client in (alice, bob):
        assert client.get('/api/today').json['reader_count'] == 2
        assert '今日已有 2 人阅读' in client.get('/').text
    assert rows(alice) == rows(bob) == [('sample.txt', site.books.name + '/series', 3)]
    assert rows(alice, 'folders') == rows(bob, 'folders') == rows(alice)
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
        week_link = page.get_by_role('link', name='七日榜', exact=True)
        day_link = page.get_by_role('link', name='一日榜', exact=True)
        assert kinds.get_by_role('link').all_text_contents() == ['点击榜', '收藏榜']
        assert kinds.get_by_role('link', name='点击榜').get_attribute('aria-current') == 'page'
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
        assert rows(client) == [('browser-test', site.books.name + '/browser-test', 3)]

        page.goto(origin + '/leaderboard')
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        folder_list = page.get_by_role('list', name='阅读次数排名')
        assert folder_list.get_by_role('listitem').count() == 1
        folder_list.get_by_role('link', name='browser-test', exact=False).click()
        page.wait_for_url('**/files?path=*')
        assert rows(client, 'folders', 'day')[0][2] == 3

        page.goto(origin + '/leaderboard')
        week_link.click()
        assert week_link.get_attribute('aria-current') == 'page'
        day_link.click()
        assert day_link.get_attribute('aria-current') == 'page'
        single = add_file(site, client, 'single/one.txt')
        for _ in range(2):
            site.store.record_reading_open(single['id'], uuid4().hex)
        page.reload()
        with page.expect_response('**/api/reader/open'):
            page.get_by_role('link', name='one.txt', exact=False).click()
        assert ('one.txt', site.books.name + '/single', 3) in rows(client)
        with page.expect_response('**/api/bookshelf/add'):
            page.get_by_role('button', name='加入书架', exact=True).click()
        site.store.add_to_shelf(site.bob['id'], single['id'])
        page.get_by_role('link', name='返回排行榜').click()
        favorites = kinds.get_by_role('link', name='收藏榜')
        favorites.click()
        assert day_link.get_attribute('aria-current') == 'page'
        week_link.click()
        assert favorites.get_attribute('aria-current') == 'page'
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        saved = page.get_by_role('list', name='收藏次数排名')
        assert saved.locator('.leaderboard-count').all_text_contents() == ['2 次']
        with page.expect_response('**/api/reader/open'):
            saved.get_by_role('link', name='one.txt', exact=False).click()
        page.get_by_role('link', name='返回排行榜').click()
        assert favorites.get_attribute('aria-current') == week_link.get_attribute('aria-current') == 'page'
        assert saved.locator('.leaderboard-count').all_text_contents() == ['2 次']
        kinds.get_by_role('link', name='点击榜').click()
        assert week_link.get_attribute('aria-current') == 'page'
        assert folder_list.locator('.leaderboard-count').all_text_contents() == ['4 次', '3 次']
        browser.close()
