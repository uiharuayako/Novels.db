"""Exercise the real WSGI boundary and SQLite ownership checks without Recoll."""
import json
import re
from urllib.parse import parse_qs, urlsplit

import bottle
import pytest
from webtest import TestApp

import account_web
from accounts import Store


PASSWORD = 'account test password long enough!'
NEW_PASSWORD = 'replacement password long enough!'


@pytest.fixture
def store(tmp_path):
    result = Store(tmp_path / 'app.sqlite3')
    result.initialize()
    return result


def make_app(store, prefix='', callbacks=None):
    app = bottle.Bottle()
    app.get('/protected')(lambda: 'private search result')
    app.get('/api/protected')(lambda: {'private': True})
    app.post('/api/protected')(lambda: {'private': True})
    app.get('/static/test.css')(lambda: 'body{}')
    app.get('/osd.xml')(lambda: '<OpenSearchDescription/>')
    app.get('/api/sign')(lambda: {'token': account_web.sign_payload({'document_id': 'document'}, 'reader')})
    app.post('/api/read-token')(lambda: {'payload': account_web.read_payload(bottle.request.json['token'], 'reader')})
    account_web.install(app, store, callbacks=callbacks)
    return TestApp(app, extra_environ={'SCRIPT_NAME': prefix} if prefix else {})


@pytest.fixture
def users(store):
    return (store.create_user('admin', PASSWORD, role='admin', must_change_password=False),
            store.create_user('member', PASSWORD, must_change_password=False))


def login(client, username='member', password=PASSWORD, target='/protected'):
    page = client.get('/login', params={'next': target})
    form = page.forms[0]
    form['username'], form['password'] = username, password
    return form.submit()


def csrf(client):
    return client.get('/api/account').json['csrf']


def test_setup_never_opens_anonymous_routes(tmp_path):
    client = make_app(Store(tmp_path / 'missing.sqlite3'))
    assert client.get('/login', status=503).content_type == 'text/html'
    assert client.get('/api/reader/file/token', status=503).json['error'] == 'setup_required'
    client.get('/static/test.css', status=200)
    client.get('/osd.xml', status=200)
    assert not (tmp_path / 'missing.sqlite3').exists()


def test_all_private_legacy_and_new_routes_are_protected(store):
    client = make_app(store)
    for path in ('/protected', '/reader', '/history', '/history?tab=progress', '/bookshelf', '/admin/users'):
        result = client.get(path, status=302)
        assert urlsplit(result.location).path == '/login'
        assert result.headers['Cache-Control'] == 'no-store'
    for path in ('/api/reader/book/0', '/preview/0', '/download/0', '/staticdoc/a', '/json', '/csv', '/api/account'):
        result = client.get(path, status=401)
        assert result.content_type == 'application/json'
        assert result.json['error'] == 'authentication_required'
        assert 'private search result' not in result.text


def test_login_requires_signed_double_submit_and_establishes_distinct_session(store, users):
    client = make_app(store)
    page = client.get('/login')
    token = page.forms[0]['csrf'].value
    client.post('/login', {'username': 'member', 'password': PASSWORD, 'csrf': token + 'x'}, status=403)
    client.post('/login', {'username': 'member', 'password': PASSWORD}, status=403)
    # A forged form token with a matching forged cookie still lacks a valid signature.
    client.set_cookie(account_web.LOGIN_CSRF_COOKIE, 'forged')
    client.post('/login', {'username': 'member', 'password': PASSWORD, 'csrf': 'forged'}, status=403)
    client.reset()
    login(client)
    before = client.cookies[account_web.SESSION_COOKIE]
    assert client.get('/protected').text == 'private search result'
    # A fresh browser login gets an independent unpredictable session token.
    client.reset()
    login(client)
    assert client.cookies[account_web.SESSION_COOKIE] != before
    client.post('/logout', {'csrf': csrf(client)})
    assert store.get_session(client.cookies.get(account_web.SESSION_COOKIE)) is None


def test_csrf_required_for_form_and_json_write(store, users):
    client = make_app(store)
    login(client)
    client.post('/api/protected', status=403)
    client.post_json('/api/account/preferences', {'reader_theme': 'dark'}, status=403)
    token = csrf(client)
    client.post_json('/api/account/preferences', {'font_size': 24}, headers={'X-CSRF-Token': token}, status=400)
    layout = {'reader_theme': 'dark', 'reader_font_family': 'serif', 'reader_line_height': 195,
              'reader_paragraph_spacing': 20, 'reader_content_width': 840,
              'reader_text_align': 'justify', 'reader_indent': 1, 'reader_preserve_publisher': 0}
    response = client.post_json('/api/account/preferences', {'preferences': layout}, headers={'X-CSRF-Token': token})
    assert all(response.json['settings']['preferences'][key] == value for key, value in layout.items())
    assert not any(key in store.get_settings(users[0]['id'])['preferences'] for key in layout)
    client.post_json('/api/account/preferences', {'preferences': {'reader_theme': 'url(evil)'}},
                     headers={'X-CSRF-Token': token}, status=400)
    client.post_json('/api/account/preferences', {'user_id': users[0]['id'], 'reader_theme': 'light'},
                     headers={'X-CSRF-Token': token}, status=400)
    assert 'font_size' not in store.get_settings(users[1]['id'])['preferences']


@pytest.mark.parametrize('target', ['https://example.com', '//example.com', '//[', '/\\example.com', '/app/../../other', '/app/%2e%2e/other', '/app/%0aother', '/application/protected'])
def test_malicious_next_cannot_leave_wsgi_mount(store, users, target):
    client = make_app(store, '/app')
    response = login(client, target=target)
    assert urlsplit(response.location).path == '/app/'
    assert 'Path=/app/' in response.headers['Set-Cookie']


def test_wsgi_mount_is_used_for_redirects_forms_and_context(store, users):
    client = make_app(store, '/app')
    response = client.get('/protected?query=book', status=302)
    parsed = urlsplit(response.location)
    assert parsed.path == '/app/login'
    assert parse_qs(parsed.query)['next'] == ['/app/protected?query=book']
    response = login(client, target='/app/protected?query=book')
    assert urlsplit(response.location).path == '/app/protected'
    context = client.get('/api/account').json
    assert context['baseURL'] == '/app'
    assert context['session']['id'] == context['sessionId']
    assert 'action="/app/account/preferences"' in client.get('/account').text


def test_cookie_security_does_not_trust_unconfigured_forwarded_scheme(store, users, monkeypatch):
    monkeypatch.delenv('RECOLL_WEBUI_TRUSTED_PROXIES', raising=False)
    client = make_app(store)
    response = client.get('/login', headers={'X-Forwarded-Proto': 'https'})
    assert 'Secure' not in response.headers['Set-Cookie']
    response = client.get('/login', extra_environ={'wsgi.url_scheme': 'https'})
    cookie = response.headers['Set-Cookie']
    assert 'Secure' in cookie and 'HttpOnly' in cookie and 'SameSite=lax' in cookie
    monkeypatch.setenv('RECOLL_WEBUI_TRUSTED_PROXIES', '127.0.0.1/32')
    trusted = make_app(store)
    response = trusted.get('/login', headers={'X-Forwarded-Proto': 'https'}, extra_environ={'REMOTE_ADDR': '127.0.0.1'})
    assert 'Secure' in response.headers['Set-Cookie']


@pytest.mark.parametrize('peer,headers,expected', [
    ('10.10.10.50', {}, 'http://10.10.10.101:8081'),
    ('10.10.10.50', {'X-Forwarded-Proto': 'https', 'X-Forwarded-Host': 'spoofed.example'},
     'http://10.10.10.101:8081'),
    ('10.10.10.100', {'X-Forwarded-Proto': 'https', 'X-Forwarded-Host': 'library.example'},
     'https://library.example'),
    ('10.10.10.100', {}, 'https://10.10.10.101:8081'),
    ('10.10.10.100', {'X-Forwarded-Proto': 'http'}, 'http://10.10.10.101:8081'),
])
def test_direct_and_proxied_requests_use_matching_redirects_and_cookies(store, monkeypatch, peer, headers, expected):
    monkeypatch.setenv('RECOLL_WEBUI_TRUSTED_PROXIES', '10.10.10.100/32')
    monkeypatch.setenv('RECOLL_WEBUI_PROXY_SCHEME', 'https')
    client = make_app(store)
    environ = {'REMOTE_ADDR': peer, 'HTTP_HOST': '10.10.10.101:8081'}
    redirect = client.get('/protected', headers=headers, extra_environ=environ, status=302)
    assert redirect.location == expected + '/login?next=%2Fprotected'
    page = client.get('/login', headers=headers, extra_environ=environ)
    assert ('Secure' in page.headers['Set-Cookie']) == expected.startswith('https:')


def test_invalid_proxy_scheme_is_rejected(store, monkeypatch):
    monkeypatch.setenv('RECOLL_WEBUI_PROXY_SCHEME', 'ftp')
    with pytest.raises(ValueError, match='RECOLL_WEBUI_PROXY_SCHEME'):
        make_app(store)


def test_initial_password_gate_and_password_change_revoke_all_sessions(store):
    store.create_user('firstlogin', PASSWORD)
    client = make_app(store)
    assert urlsplit(login(client, username='firstlogin').location).path == '/account/password'
    token = client.cookies[account_web.SESSION_COOKIE]
    client.get('/protected', status=302)
    assert client.get('/api/protected', status=403).json['error'] == 'password_change_required'
    page = client.get('/account/password')
    form = page.forms[1] if len(page.forms) > 1 else page.forms[0]
    form['old_password'], form['password'], form['password_confirm'] = PASSWORD, NEW_PASSWORD, NEW_PASSWORD
    form.submit(status=200)
    assert store.get_session(token) is None
    login(client, username='firstlogin', password=NEW_PASSWORD)
    client.get('/protected', status=200)


def test_member_cannot_manage_users_and_last_admin_is_protected(store, users):
    client = make_app(store)
    login(client)
    client.get('/admin/users', status=403)
    client.post('/admin/users', {'csrf': csrf(client), 'username': 'illegal', 'password': PASSWORD}, status=403)
    assert len(store.list_users()) == 2
    admin = make_app(store)
    login(admin, 'admin')
    admin.post('/admin/users/' + users[0]['id'] + '/update', {'csrf': csrf(admin), 'action': 'delete'}, status=409)
    admin.post('/admin/users', {'csrf': csrf(admin), 'username': 'created', 'password': PASSWORD})
    assert next(item for item in store.list_users() if item['username'] == 'created')['role'] == 'member'


def test_admin_user_pages_show_registration_and_latest_successful_login(store, users):
    member = users[1]
    for index in range(10):
        store.create_user('reader%02d' % index, PASSWORD)
    login(make_app(store))
    login(make_app(store))
    last_login = store.list_logins(member['id'])['items'][0]['created_at']
    client = make_app(store, '/library')
    login(client, 'admin')
    first = client.get('/admin/users').html
    rows = first.select('.account-user-row')
    assert [row.h3.get_text() for row in rows] == ['reader%02d' % i for i in reversed(range(10))]
    assert all('暂无记录' in row.get_text() for row in rows)
    assert first.select_one('a[rel=next]')['href'] == '/library/admin/users?page=2'
    second = client.get('/admin/users?page=2').html
    rows = second.select('.account-user-row')
    assert [row.h3.get_text() for row in rows] == ['member', 'admin']
    assert [float(t['data-utc']) for t in rows[0].select('time')] == [member['created_at'], last_login]
    assert second.select_one('a[rel=prev]')['href'] == '/library/admin/users?page=1'
    assert not second.select('a[rel=next]')
    activity = '/admin/users/' + member['id'] + '/activity?page=2'
    assert rows[0].select_one('.account-actions a')['href'] == '/library' + activity
    assert client.get(activity).html.select_one('main a')['href'] == '/library/admin/users?page=2'
    assert len(client.get('/admin/users?page=invalid').html.select('.account-user-row')) == 10
    assert len(client.get('/admin/users?page=999').html.select('.account-user-row')) == 2
    result = client.post('/admin/users/' + member['id'] + '/update?page=2',
                         {'csrf': csrf(client), 'action': 'delete'}, status=302)
    assert parse_qs(urlsplit(result.location).query)['page'] == ['2']
    assert len(client.get('/admin/users?page=2').html.select('.account-user-row')) == 1


def test_history_and_session_ids_cannot_cross_accounts(store, users):
    admin, member = users
    event = store.begin_search(admin['id'], {'query': 'private admin query'}, {}, 'v1')
    store.complete_search(admin['id'], event, {'query': 'private admin query'}, {}, 1)
    _, other_session = store.authenticate('admin', PASSWORD)
    client = make_app(store)
    login(client)
    assert 'private admin query' not in client.get('/history').text
    token = csrf(client)
    client.post('/history/search/delete', {'csrf': token, 'id': event, 'user_id': admin['id']}, status=404)
    client.post('/account/sessions/revoke', {'csrf': token, 'session_id': other_session['id']}, status=404)
    assert len(store.list_searches(admin['id'])['items']) == 1
    assert any(item['id'] == other_session['id'] for item in store.list_sessions(admin['id']))


def test_history_overview_previews_both_categories_and_preserves_mounted_pagination(store, users):
    uid = users[1]['id']
    settings = store.get_settings(uid)
    for index in range(21):
        path = f'/books/{index}.txt'
        book = store.register_document('library', 'file://' + path, path, title=f'Book {index}', format='txt')
        store.open_reading(uid, book['id'], settings['reading_epoch'], settings['progress_epoch'])
        if index == 0:
            store.save_progress(uid, book['id'], {'chunkIndex': 1}, 0, 'tab', 1, settings['progress_epoch'], progress=42)
        query = {'query': f'Query {index}'}
        event = store.begin_search(uid, query, {}, 'v1')
        store.complete_search(uid, event, query, {}, 1)
    client = make_app(store, '/library')
    login(client)
    overview = client.get('/history')
    assert not overview.html.select('main .account-tabs, main a[href*="tab=saved"], main a[href*="tab=progress"]')
    assert not overview.html.select('form[action$="/progress/delete"]')
    assert len(overview.html.select('main .account-history-tools')) == 1
    assert [card.get_text() for card in overview.html.select('[aria-labelledby=history-reading] li h3')] == [
        'Book 20', 'Book 19', 'Book 18',
    ]
    assert [card.get_text() for card in overview.html.select('[aria-labelledby=history-search] li h3')] == [
        'Query 20', 'Query 19', 'Query 18',
    ]
    for tab, first_title in (('reading', 'Book 0'), ('search', 'Query 0')):
        first = client.get('/history?tab=' + tab)
        assert len(first.html.select('.account-history-list li')) == 20
        next_url = first.html.select_one('.account-pagination a')['href']
        assert next_url.startswith(f'/library/history?tab={tab}&cursor=')
        last = client.get(next_url.removeprefix('/library'))
        assert [card.get_text() for card in last.html.select('.account-history-list li h3')] == [first_title]
        assert not last.html.select('.account-pagination a')
        if tab == 'reading':
            reader = last.html.select_one('.account-history-list a')['href']
            assert parse_qs(urlsplit(reader).query)['return_to'] == [next_url]
            assert '已读 42%' in last.text


def test_only_saved_positions_outside_recent_history_have_a_separate_entry(store, users):
    uid = users[1]['id']
    settings = store.get_settings(uid)
    client = make_app(store, '/library')
    login(client)
    book = store.register_document('library', 'file:///books/one.txt', '/books/one.txt', title='One', format='txt')
    store.import_progress(uid, book['id'], {'chunkIndex': 2}, settings['progress_epoch'])
    home = client.get('/history')
    assert 'One' not in home.html.select_one('main').get_text()
    assert home.html.select_one('.history-saved')['href'] == '/library/history?tab=saved'
    positions = client.get('/history?tab=saved')
    assert [title.text for title in positions.html.select('li h3')] == ['One']
    assert '已保存位置' in positions.text
    assert not positions.html.select('form[action$="/reading/delete"]')
    assert not positions.html.select('progress')
    other = make_app(store)
    login(other, 'admin')
    assert not other.get('/history?tab=saved', {'user_id': uid}).html.select('li h3')
    store.open_reading(uid, book['id'], settings['reading_epoch'], settings['progress_epoch'])
    assert not client.get('/history').html.select('.history-saved')
    assert not client.get('/history?tab=saved').html.select('li h3')
    assert client.get('/history?tab=reading').html.select_one('li h3').text == 'One'
    store.delete_reading(uid, book['id'])
    saved = client.get('/history?tab=saved')
    clear_all = next(form for form in saved.forms.values() if form.action.endswith('/history/reading/clear'))
    assert clear_all['include_progress'].value == '1'
    assert clear_all['return_tab'].value == 'saved'
    assert clear_all.submit().location.endswith('/library/history?tab=saved&changed=reading-all')
    assert not client.get('/history').html.select('.history-saved')
    assert store.get_progress(uid, book['id']) is None
    store.import_progress(uid, book['id'], {'chunkIndex': 3}, store.get_settings(uid)['progress_epoch'])
    saved = client.get('/history?tab=saved')
    clear = next(form for form in saved.forms.values() if form.action.endswith('/history/progress/delete'))
    assert clear.submit().location.endswith('/library/history?tab=saved&changed=progress')
    assert not client.get('/history').html.select('.history-saved')
    assert store.get_progress(uid, book['id']) is None


def test_empty_history_only_offers_cleanup_for_a_retained_folder_resume(store, users):
    uid = users[1]['id']
    client = make_app(store)
    login(client)
    empty = client.get('/history')
    assert not empty.html.select('main form')
    assert len(empty.html.select('main a[href="/"]')) == 1
    assert len(client.get('/bookshelf').html.select('main a[href="/"]')) == 1
    book = store.register_document('library', 'file:///books/one.txt', '/books/one.txt', format='txt')
    store.save_settings(uid, flags={'reading_history_enabled': False})
    settings = store.get_settings(uid)
    store.open_reading(uid, book['id'], settings['reading_epoch'], settings['progress_epoch'], folder_key='folder')
    page = client.get('/history')
    assert not page.html.select('.history-saved')
    assert len(page.html.select('main form')) == 1
    clear = next(form for form in page.forms.values() if 'include_progress' in form.fields)
    assert clear.submit(status=302).location.endswith('/history?changed=reading-all')
    assert store.get_folder_resume(uid, 'folder') is None
    assert not client.get('/history').html.select('main form')


def test_history_labels_zero_small_and_normal_saved_progress(store, users):
    uid = users[1]['id']
    book = store.register_document('library', 'file:///books/book.txt', '/books/book.txt', format='txt')
    settings = store.get_settings(uid)
    store.open_reading(uid, book['id'], settings['reading_epoch'], settings['progress_epoch'])
    store.add_to_shelf(uid, book['id'])
    client = make_app(store)
    login(client)
    for revision, (value, label) in enumerate([(0, '已读 0%'), (0.5, '已读 <1%'), (37.5, '已读 38%')]):
        store.save_progress(uid, book['id'], {'chunkIndex': 0}, revision, 'tab', revision + 1,
                            settings['progress_epoch'], progress=value)
        assert client.get('/bookshelf').html.select_one('progress')['aria-label'] == label
        for tab in ('reading', 'progress'):
            page = client.get('/history?tab=' + tab)
            assert page.html.select_one('.app-reading-progress span').get_text() == label
            assert float(page.html.select_one('progress')['value']) == value


def test_activity_pages_enforce_roles_and_show_existing_history(store, users):
    admin, member = users
    query = {'query': 'member private search'}
    event = store.begin_search(member['id'], query, {}, 'v1')
    store.complete_search(member['id'], event, query, {}, 2)
    book = store.register_document('library', 'file:///books/a.txt', '/books/a.txt', title='Member Book', format='txt')
    settings = store.get_settings(member['id'])
    store.open_reading(member['id'], book['id'], settings['reading_epoch'], settings['progress_epoch'])
    store.authenticate('member', PASSWORD, address='203.0.113.8', device_label='Member browser')

    member_client = make_app(store)
    login(member_client)
    member_client.get('/admin/users/' + member['id'] + '/activity', status=403)
    member_client.get('/admin/users/' + admin['id'] + '/activity?tab=login', status=403)
    personal = member_client.get('/account/logins?user_id=' + admin['id']).text
    assert 'Member browser' in personal and '203.0.113.8' in personal

    admin_client = make_app(store)
    login(admin_client, 'admin')
    path = '/admin/users/' + member['id'] + '/activity'
    assert 'Member Book' in admin_client.get(path).text
    assert 'member private search' in admin_client.get(path + '?tab=search').text
    assert 'Member browser' in admin_client.get(path + '?tab=login').text
    assert 'Member browser' not in admin_client.get('/account/logins').text
    admin_client.get('/admin/users/missing/activity', status=404)
    store.update_user(admin['id'], member['id'], 'disable')
    assert 'Member Book' in admin_client.get(path).text


@pytest.mark.parametrize('trusted,expected', [(False, '10.0.0.9'), (True, '203.0.113.6')])
def test_login_history_uses_trusted_proxy_address(store, users, monkeypatch, trusted, expected):
    monkeypatch.setenv('RECOLL_WEBUI_TRUSTED_PROXIES', '10.0.0.9/32' if trusted else '')
    client = make_app(store)
    page = client.get('/login')
    form = page.forms[0]
    form['username'], form['password'] = 'member', PASSWORD
    form.submit(headers={'X-Forwarded-For': '203.0.113.6', 'User-Agent': 'Test terminal'},
                extra_environ={'REMOTE_ADDR': '10.0.0.9'})
    assert expected in client.get('/account/logins').text
    assert 'Test terminal' in client.get('/account/logins').text
    client.post('/logout', {'csrf': csrf(client)})
    assert store.list_logins(users[1]['id'])['items'][0]['address'] == expected


def test_tokens_are_bound_to_user_session_and_purpose(store, users):
    first, second = make_app(store), make_app(store)
    login(first)
    signed = first.get('/api/sign').json['token']
    assert first.post_json('/api/read-token', {'token': signed}, headers={'X-CSRF-Token': csrf(first)}).json['payload'] == {'document_id': 'document'}
    login(second)
    assert second.post_json('/api/read-token', {'token': signed}, headers={'X-CSRF-Token': csrf(second)}).json['payload'] is None
    first.post('/logout', {'csrf': csrf(first)})
    first.post_json('/api/read-token', {'token': signed}, status=401)


def test_context_and_history_escape_untrusted_display_and_query(store, users):
    admin = users[0]
    store.update_user(admin['id'], admin['id'], 'update', display_name='</script><script>alert(1)</script>')
    query = {'query': '<img src=x onerror=alert(1)>'}
    event = store.begin_search(admin['id'], query, {}, 'v1')
    store.complete_search(admin['id'], event, query, {}, 1)
    client = make_app(store)
    login(client, 'admin')
    page = client.get('/history')
    assert '<img src=x onerror=alert(1)>' not in page.text
    context_text = re.search(r'<script id="recoll-account-data" type="application/json">(.*?)</script>', page.text).group(1)
    assert '</script>' not in context_text
    assert json.loads(context_text)['user']['display_name'] == '</script><script>alert(1)</script>'


def test_bookshelf_is_private_and_removal_keeps_reading_progress(store, users):
    document = store.register_document('library', 'file:///books/book.txt', '/books/book.txt', title='Private shelf title', format='txt')
    store.add_to_shelf(users[0]['id'], document['id'])
    client = make_app(store)
    login(client)
    assert 'Private shelf title' not in client.get('/bookshelf').text
    client.post('/bookshelf/remove', {'csrf': csrf(client), 'document_id': document['id']}, status=404)
    assert store.is_on_shelf(users[0]['id'], document['id'])


def test_import_callback_receives_only_authenticated_csrf_protected_request(store, users):
    received = []
    client = make_app(store, callbacks={'legacy_import': lambda data: received.append((account_web.current_user()['id'], data)) or {'imported': []}})
    client.post_json('/api/account/import', {'positions': []}, status=401)
    login(client)
    client.post_json('/api/account/import', {'positions': []}, status=403)
    body = {'positions': [], 'progress_epoch': 1, 'overwrite': False}
    client.post_json('/api/account/import', body, headers={'X-CSRF-Token': csrf(client)})
    assert received == [(users[1]['id'], body)]


@pytest.mark.parametrize('bind', [False, True, 'community'])
def test_discord_admission(store, users, monkeypatch, bind):
    import time
    from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
    from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat
    from discord_auth import Discord
    from accounts import ValidationError

    key = Ed25519PrivateKey.generate()
    for name, value in dict(ENABLED='true', CLIENT_ID='1', CLIENT_SECRET='secret',
                            BOT_TOKEN='token', PUBLIC_KEY=key.public_key().public_bytes(Encoding.Raw, PublicFormat.Raw).hex(),
                            GUILD_ID='2', VERIFY_CHANNEL_ID='3', READER_ROLE_ID='4',
                            REDIRECT_URI='https://example.org/auth/discord/callback').items():
        monkeypatch.setenv('DISCORD_' + name, value)
    if bind == 'community':
        for setting, value in [('CHAT_CHANNEL_ID','10'),('NOTICE_MESSAGE_ID','11'),('AGREED_ROLE_ID','12')]:
            monkeypatch.setenv('DISCORD_' + setting, value)
    member = dict(user={'id': '5', 'username': 'member'}, roles=['4'], joined_at='first')

    def api(self, path, method='GET', data=None, auth=None, timeout=8):
        if path == '/oauth2/token':
            return {'access_token': 'access'}
        if path == '/users/@me':
            assert auth == 'Bearer access'
            return member['user']
        if path in ('/guilds/2/members/5/roles/4', '/guilds/2/members/5/roles/12'):
            assert method == 'PUT' and auth == 'Bot token'
            member['roles'].append(path.split('/')[-1])
            return
        assert path in ('/guilds/2/members/5', '/guilds/2/members/6')
        return member

    monkeypatch.setattr(Discord, 'api', api)
    invite = 'https://discord.gg/example' if bind else ''
    monkeypatch.setenv('DISCORD_INVITE_URL', invite)
    client = make_app(store)
    page = client.get('/login')
    button = page.html.select_one('a.discord-login')
    assert '使用 Discord 登录' in button.text
    assert 'discord.com/channels/' not in page.text
    if invite:
        assert button.find_next_sibling('a')['href'] == invite
    else:
        assert '加入 Discord' not in page.text

    def authorize(status=302, binding=False):
        start = (client.post('/account/discord/bind', {'csrf': csrf(client)})
                 if binding else client.get('/auth/discord'))
        state = parse_qs(urlsplit(start.location).query)['state'][0]
        return client.get('/auth/discord/callback', {'state': state, 'code': 'abc'}, status=status)

    client.get('/auth/discord/callback?state=bad&code=abc', status=400)
    denied = authorize(403)
    assert '加入 Discord' in denied.text and '开通文库权限' in denied.text
    if invite:
        assert invite in denied.text
    client.post_json('/discord/interactions', {'type': 1}, status=401)

    def event(payload):
        raw = json.dumps(payload).encode()
        ts = str(int(time.time()))
        return client.post('/discord/interactions', raw, content_type='application/json',
                           headers={'X-Signature-Timestamp': ts,
                                    'X-Signature-Ed25519': key.sign(ts.encode() + raw).hex()}).json

    assert event({'type': 1}) == {'type': 1}
    click = dict(type=3, application_id='1', guild_id='2', channel_id='3', id='6',
                 member=member, data={'custom_id': 'novels_open'})
    event(dict(click, channel_id='9'))
    authorize(403)
    member['roles'].clear()
    if bind == 'community':
        def command(name, action, channel='10'):
            return event(dict(click, type=2, channel_id=channel, id=str(action), data=dict(name=name)))['data']

        assert '置顶' in command('register', 7)['content']
        assert '置顶' in event(click)['data']['content']
        notice = dict(click, data=dict(custom_id='novels_rules'), message=dict(id='11', pinned=True))
        rules = event(notice)['data']
        assert rules['flags'] == 64
        assert '置顶' in command('register', 8)['content']
        event(dict(click, id='9', data=dict(custom_id=rules['components'][0]['components'][0]['custom_id'])))
        assert member['roles'] == ['12']
        assert '仅限' in command('register', 10, '3')['content']
        authorize(403)
        assert '已激活' in command('register', 11)['content']
        authorize()
        home = client.get('/api/account').json['user']['id']
        original = client

        def connect(action, username, wrong=False):
            nonlocal client
            response = command('bind', action)
            assert response['flags'] == 64
            target = response['components'][0]['components'][0]['url'].split('example.org')[1]
            client = make_app(store)
            page = client.get(target).follow()
            form = page.forms[0]
            form['username'],form['password'] = username,PASSWORD
            confirm = form.submit().follow()
            assert '确认绑定' in confirm.text
            start = next(f for f in confirm.forms.values() if f.action.endswith('/discord/bind')).submit()
            state = parse_qs(urlsplit(start.location).query)['state'][0]
            if wrong:
                member['user']['id'] = '6'
            client.get('/auth/discord/callback', {'state':state,'code':'abc'},status=403 if wrong else 302)
            member['user']['id'] = '5'
            if not wrong:
                assert '已失效' in client.get(target).text

        connect(12, 'member', True)
        assert store.discord_link(home)
        connect(13, 'member')
        original.get('/api/account',status=401)
        assert store.discord_link(users[1]['id'])
        client = make_app(store)
        authorize()
        previous = client
        connect(14, 'admin')
        previous.get('/api/account',status=401)
        assert not store.discord_link(users[1]['id'])
        client.post('/account/discord/unlink', {'csrf':csrf(client)})
        assert store.discord_link(home)
        member['roles'].remove('12')
        client = make_app(store)
        authorize(403)
        return
    assert event(click)['data']['flags'] == 64
    if bind:
        login(client)
        authorize(binding=True)
        assert '已绑定' in client.get('/account').text
        client = make_app(store)
    authorize()
    uid = client.get('/api/account').json['user']['id']
    assert (uid == users[1]['id']) == bind
    if bind:
        authorize(403, binding=True)
    mobile = make_app(store)
    page = mobile.get('/login', headers={'User-Agent': 'NovelsDB-Android'})
    browser = make_app(store)
    start = browser.get(page.html.select_one('a.discord-login')['href'])
    state = parse_qs(urlsplit(start.location).query)['state'][0]
    result = browser.get('/auth/discord/callback', {'code': 'abc', 'state': state})
    form = page.forms[0]
    form['discord_code'] = result.html.select_one('input[readonly]')['value']
    form.submit(status=302)
    assert mobile.get('/api/account').json['user']['id'] == uid
    form.submit(status=403)
    if not bind:
        with pytest.raises(ValidationError):
            store.update_user(users[0]['id'], uid, 'reset-password', password=PASSWORD)
    member['roles'].clear()
    with store._connection(write=True) as db:
        db.execute('UPDATE discord_sessions SET checked=0')
    client.get('/api/account', status=401)
    authorize(403)
    member.update(roles=['4'], joined_at='second')
    authorize(403)
    event(dict(click, id='7'))
    authorize()
    assert client.get('/api/account').json['user']['id'] == uid
    store.update_user(users[0]['id'], uid, 'disable')
    client.get('/api/account', status=401)
    authorize(403)
