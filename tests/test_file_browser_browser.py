"""Real Chromium file navigation, bounded pages and mounted reader round trips."""
import json
import os
import shutil
import threading
from pathlib import Path
from urllib.parse import parse_qs, urlencode, urlsplit
from wsgiref.simple_server import make_server, WSGIRequestHandler

import pytest

from test_webui_integration import recoll_index, site, client_for
from test_file_browser_integration import browse_folder, listing, mixed_byte_names
from test_app_experience_browser import route_site, PREFIX

playwright_api = pytest.importorskip('playwright.sync_api')


@pytest.fixture
def browser():
    executable = os.environ.get('RECOLL_TEST_CHROMIUM') or shutil.which('chromium')
    if not executable:
        pytest.skip('Chromium is required')
    with playwright_api.sync_playwright() as playwright:
        instance = playwright.chromium.launch(headless=True, executable_path=executable, args=['--no-sandbox'])
        yield instance
        instance.close()


def wait_loaded(page):
    playwright_api.expect(page.locator('.files-list')).not_to_have_attribute('aria-busy', 'true')


def test_admin_can_select_current_directory_for_index_refresh(site, browser):
    folder = site.books / '中文 & 目录'
    folder.mkdir()
    origin = 'http://recoll.test' + PREFIX
    for username in ('alice', 'bob'):
        page = browser.new_page()
        route_site(page, client_for(site, username, prefix=PREFIX))
        page.goto(origin + '/files?' + urlencode({'path': str(folder)}))
        playwright_api.expect(page.locator('#files-heading')).to_have_text(folder.name)
        action = page.get_by_role('link', name='刷新此目录的索引')
        if username == 'alice':
            action.click()
            playwright_api.expect(page.locator('input[name=directory]')).to_have_value(str(folder))
        else:
            playwright_api.expect(action).to_have_count(0)
        page.close()


@pytest.fixture
def live_origin(site):
    # Real HTTP keeps redirects and reader resources on the same test origin.
    def mounted(environ, start_response):
        environ['SCRIPT_NAME'] = PREFIX
        environ['PATH_INFO'] = environ['PATH_INFO'].removeprefix(PREFIX) or '/'
        return site.app(environ, start_response)

    class QuietHandler(WSGIRequestHandler):
        def log_message(self, *args):
            pass

    server = make_server('127.0.0.1', 0, mounted, handler_class=QuietHandler)
    worker = threading.Thread(target=server.serve_forever, daemon=True)
    worker.start()
    try:
        yield f'http://127.0.0.1:{server.server_port}'
    finally:
        server.shutdown()
        server.server_close()
        worker.join()


@pytest.mark.parametrize('width', [1280, 320])
def test_collapsed_navigation_shortcuts(site, browser, live_origin, width):
    client = client_for(site, prefix=PREFIX)
    page = browser.new_page(viewport={'width': width, 'height': 800}, is_mobile=width < 700, has_touch=width < 700)
    origin = live_origin + PREFIX
    page.context.add_cookies([dict(name=c.name, value=c.value, url=origin + '/') for c in client.cookiejar])
    page.goto(origin + '/')
    nav = page.get_by_role('navigation', name='主要导航')
    for label, path in [('文件浏览', '/files'), ('排行榜', '/leaderboard'), ('词库速查', '/character-lookup'),
                        ('我的书架', '/bookshelf'), ('历史记录', '/history'), ('我的分享', '/shares'), ('发现文档', '/')]:
        link = nav.get_by_role('link', name=label, exact=True)
        assert not page.locator('.app-sidebar-disclosure').evaluate('node => node.open')
        playwright_api.expect(link.locator('svg')).to_be_in_viewport()
        link.click()
        page.wait_for_url(origin + path)
        assert link.get_attribute('aria-current') == 'page'
    app = nav.get_by_role('link', name='手机 App')
    playwright_api.expect(app.locator('svg')).to_be_in_viewport()
    assert app.get_attribute('href') == 'https://github.com/uiharuayako/Novels.db/releases'


@pytest.mark.parametrize('width', [1280, 390, 320])
def test_file_navigation_special_names_and_reader_round_trip(site, browse_folder, browser, live_origin, width):
    child = browse_folder / '中文 & <资料>'
    child.mkdir()
    (child / 'empty').mkdir()
    title = '未索引 <img src=x onerror=alert(1)> & 阅读.txt'
    body = '这是从文件浏览直接打开的未索引正文。'
    (child / title).write_text(body, encoding='utf-8')
    (child / '同目录下一册.txt').write_text('这是同目录下一册的正文。', encoding='utf-8')
    (child / 'unsupported.bin').touch()
    client = client_for(site, prefix=PREFIX)
    page = browser.new_page(viewport={'width': width, 'height': 900}, is_mobile=width < 700, has_touch=width < 700)
    errors = []
    page.on('pageerror', lambda error: errors.append(str(error)))
    page.context.add_cookies([dict(name=cookie.name, value=cookie.value, url=live_origin + PREFIX + '/')
                              for cookie in client.cookiejar])
    page.goto(live_origin + PREFIX + '/files')
    wait_loaded(page)
    toggle = page.get_by_label('站点导航', exact=True)
    toggle.click()
    navigation = page.get_by_role('navigation', name='主要导航')
    assert navigation.get_by_role('link').all_text_contents() == [
        '发现文档', '文件浏览', '排行榜', '词库速查', '我的书架', '历史记录', '我的分享', '手机 App',
    ]
    playwright_api.expect(navigation.get_by_role('link', name='手机 App')).to_have_attribute(
        'href', 'https://github.com/uiharuayako/Novels.db/releases',
    )
    assert page.locator('.account-nav [aria-current=page]').inner_text() == '文件浏览'
    for box in page.locator('.account-nav a').evaluate_all('nodes => nodes.map(node => { const r=node.getBoundingClientRect(); return {left:r.left,right:r.right}; })'):
        assert 0 <= box['left'] < box['right'] <= width
    toggle.click()
    page.locator('.files-list').get_by_role('link', name=site.books.name, exact=True).click()
    page.locator('.files-list').get_by_role('link', name=browse_folder.name, exact=True).click()
    page.locator('.files-list').get_by_role('link', name=child.name, exact=True).click()
    playwright_api.expect(page.locator('#files-heading')).to_have_text(child.name)
    assert page.evaluate('window.scrollY') == 0
    assert page.locator('.files-name *').count() == 0
    assert page.get_by_text('暂不支持在线阅读', exact=True).is_visible()
    page.locator('.files-list').get_by_role('link', name='empty', exact=True).click()
    playwright_api.expect(page.locator('.files-status')).to_have_text('此目录没有可显示的文件或文件夹。')
    page.get_by_role('link', name='返回上级', exact=True).click()
    with page.expect_download() as from_files:
        page.get_by_role('link', name='下载原文件 · ' + title, exact=True).click()
    # Chromium replaces angle brackets in the suggested local filename.
    assert from_files.value.suggested_filename == title.replace('<', '_').replace('>', '_')
    assert from_files.value.path().read_bytes() == body.encode()
    page.locator('.files-list').get_by_role('link', name=title, exact=True).focus()
    page.keyboard.press('Enter')
    page.wait_for_url('**/library/reader?**')
    assert toggle.count() == 0
    page.frame_locator('#page-area iframe').get_by_text(body, exact=True).wait_for()
    sidebar_toggle = page.get_by_role('button', name='打开或收起阅读导航')
    if sidebar_toggle.get_attribute('aria-expanded') == 'false':
        sidebar_toggle.click()
    books = page.get_by_role('tabpanel', name='目录')
    playwright_api.expect(books.locator('[aria-current="true"]')).to_contain_text(title)
    next_book = books.get_by_role('button', name='同目录下一册', exact=False)
    playwright_api.expect(next_book).to_be_visible()
    page.screenshot(path=str(site.root / f'web-txt-directory-{width}.png'))
    next_book.focus()
    page.keyboard.press('Enter')
    page.frame_locator('#page-area iframe').get_by_text('这是同目录下一册的正文。', exact=True).wait_for()
    playwright_api.expect(books.locator('[aria-current="true"]')).to_contain_text('同目录下一册')
    share = page.get_by_role('link', name='分享此书')
    opened = page.locator('#page-area[data-opened-document]')
    opened.wait_for()
    document_id = opened.get_attribute('data-opened-document')
    assert parse_qs(urlsplit(share.get_attribute('href')).query) == {'document_id': [document_id]}
    with page.expect_download() as from_reader:
        page.get_by_role('link', name='下载原文件', exact=True).click()
    assert from_reader.value.suggested_filename == '同目录下一册.txt'
    assert from_reader.value.path().read_bytes() == (child / '同目录下一册.txt').read_bytes()
    page.get_by_role('link', name='返回文件浏览', exact=True).click()
    page.wait_for_url('**/library/files?**')
    playwright_api.expect(page.locator('#files-heading')).to_have_text(child.name)
    assert page.locator('.files-list').get_by_role('link', name=title, exact=True).is_visible()
    assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
    page.screenshot(path=str(site.root / f'files-{width}.png'), full_page=True)
    assert not errors, errors


def test_reader_scrolls_both_ways_with_a_bounded_sidebar(site, browse_folder, browser, live_origin):
    for i in range(255):
        ext = 'md' if i in (105, 144) else 'txt'
        (browse_folder / f'{i:04d}.{ext}').write_text(f'正文 {i}')
    origin = live_origin + PREFIX
    client = client_for(site, prefix=PREFIX)
    page = browser.new_page(viewport={'width': 1280, 'height': 820})
    page.context.add_cookies([dict(name=c.name, value=c.value, url=origin + '/') for c in client.cookiejar])
    pages, errors = [], []
    page.on('pageerror', lambda error: errors.append(str(error)))
    page.on('request', lambda request: pages.append(request.url) if '/api/reader/book?' in request.url else None)
    page.goto(origin + '/files/open?' + urlencode({'path': str(browse_folder / '0125.txt')}))
    page.locator('#page-area[data-opened-document]').wait_for()
    sidebar = page.locator('#reader-booklist')
    books = sidebar.locator('.reader-book-item')
    active = sidebar.locator('[aria-current=true]')
    playwright_api.expect(active).to_contain_text('0125.txt')
    playwright_api.expect(active).to_be_in_viewport()
    assert books.count() == 40 and len(pages) == 1
    page.route('**/api/reader/book?*before_id=*', lambda route: route.fulfill(status=503), times=1)
    sidebar.evaluate('list => list.scrollTop = 0')
    retry = sidebar.get_by_role('button', name='加载失败，点击重试')
    playwright_api.expect(retry).to_be_visible()
    playwright_api.expect(active).to_contain_text('0125.txt')
    retry.click()
    playwright_api.expect(books.first).to_contain_text('0065.txt')
    assert len(pages) == 3 and pages[-2] == pages[-1] and 'before_id=' in pages[-1]
    for last in (184, 224, 254):
        sidebar.evaluate('list => list.scrollTop = list.scrollHeight')
        playwright_api.expect(books.last).to_contain_text(f'{last:04d}.txt')
        assert books.count() <= 80
    assert len(pages) == 6
    assert sidebar.locator('[data-direction="1"]').count() == 0
    books.last.click()
    page.frame_locator('#page-area iframe').get_by_text('正文 254', exact=True).wait_for()
    playwright_api.expect(page.locator('#reader-next-book')).to_be_disabled()
    playwright_api.expect(active).to_contain_text('0254.txt')
    assert not errors


def test_mobile_folder_continues_into_next_page_and_downloads_only_current_book(
        site, browse_folder, browser, live_origin, monkeypatch):
    monkeypatch.setattr(site.module, 'READER_DIRECTORY_PAGE_SIZE', 2)
    for i in (1, 2, 10):
        (browse_folder / f'卷{i}.txt').write_text(f'本卷正文 {i}')
    client = client_for(site, prefix=PREFIX)
    opened = client.get('/files/open', {'path': str(browse_folder / '卷1.txt')}, status=303)
    book_id = parse_qs(urlsplit(opened.location).query)['document_id'][0]
    origin = live_origin + PREFIX
    page = browser.new_page(viewport={'width': 320, 'height': 840}, is_mobile=True, has_touch=True)
    page.context.add_cookies([dict(name=c.name, value=c.value, url=origin + '/') for c in client.cookiejar])
    page.goto(origin + '/reader?' + urlencode(dict(mode='folder', document_id=book_id)))
    content = page.frame_locator('#page-area iframe').locator('body')
    playwright_api.expect(content).to_contain_text('本卷正文 1')
    page.locator('#reader-progress-next-book').click()
    playwright_api.expect(content).to_contain_text('本卷正文 2')
    with page.expect_request('**/api/reader/folder?*after_id=*'):
        page.locator('#reader-book-end-next').click()
    playwright_api.expect(content).to_contain_text('本卷正文 10')
    playwright_api.expect(page.locator('#reader-progress-next-book')).to_be_disabled()
    playwright_api.expect(page.locator('#reader-book-end')).to_contain_text('已到书单末尾')
    with page.expect_download() as saved:
        page.get_by_role('link', name='下载原文件').click()
    assert saved.value.suggested_filename == '卷10.txt'
    assert saved.value.path().read_bytes() == (browse_folder / '卷10.txt').read_bytes()
    page.locator('#reader-progress-prev-book').click()
    playwright_api.expect(content).to_contain_text('本卷正文 2')

    # The Android bridge must keep the live link for the current volume.
    assert page.locator('#reader-meta .reader-document-info').count() == 0
    controls = Path(__file__).resolve().parents[1] / 'android/app/src/main/assets/reader-controls.js'
    page.evaluate(controls.read_text(encoding='utf-8'))
    downloads = page.locator('#reader-toolbar a[download], #reader-toolbar a[href="novels-reader://download"]')
    assert downloads.count() == 1
    assert downloads.get_attribute('download') == '卷2.txt'
    back = page.locator('.reader-toolbar-left a')
    assert back.get_attribute('href') == PREFIX + '/'
    page.evaluate('window.novelsAndroid.useNativeBack()')
    assert back.get_attribute('href') == 'novels-reader://back'
    assert back.get_attribute('aria-label') == '返回上一页'


def test_mixed_byte_names_show_unavailable_without_blocking_reader(site, mixed_byte_names, browser, live_origin):
    client = client_for(site, prefix=PREFIX)
    page = browser.new_page(viewport={'width': 390, 'height': 844})
    errors = []
    page.on('pageerror', lambda error: errors.append(str(error)))
    page.context.add_cookies([dict(name=cookie.name, value=cookie.value, url=live_origin + PREFIX + '/')
                              for cookie in client.cookiejar])
    page.goto(live_origin + PREFIX + '/files?' + urlencode({'path': str(mixed_byte_names['root'])}))
    wait_loaded(page)
    reason = '名称或目标路径不是有效 UTF-8，无法打开'
    disabled = page.locator('.files-row').filter(has_text=reason)
    assert disabled.count() == 5 and disabled.locator('a').count() == 0
    assert set(disabled.locator('.files-name').all_text_contents()) == mixed_byte_names['unavailable']
    assert page.locator('.files-name *').count() == 0
    assert page.locator('.files-row').count() == 6
    assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
    page.screenshot(path=str(site.root / 'mixed-names-390.png'), full_page=True)
    page.get_by_role('link', name='可读.txt', exact=True).click()
    page.wait_for_url('**/library/reader?**')
    page.frame_locator('#page-area iframe').get_by_text('混合名称目录中的正常正文。', exact=True).wait_for()
    page.get_by_role('link', name='返回文件浏览', exact=True).click()
    playwright_api.expect(page.locator('.files-row')).to_have_count(6)
    assert page.locator('.files-row').filter(has_text=reason).locator('a').count() == 0
    assert not errors, errors


def test_unavailable_folder_has_a_working_way_back_to_roots(site, browse_folder, browser):
    page = browser.new_page(viewport={'width': 320, 'height': 740})
    route_site(page, client_for(site, prefix=PREFIX))
    origin = 'http://recoll.test' + PREFIX
    page.goto(origin + '/files?' + urlencode({'path': str(browse_folder / 'missing')}))
    playwright_api.expect(page.locator('#files-heading')).to_have_text('无法打开目录')
    page.get_by_role('link', name='文库根目录').click()
    playwright_api.expect(page.locator('#files-heading')).to_have_text('文库根目录')
    playwright_api.expect(page.locator('.files-list')).to_contain_text(site.books.name)


def test_five_pages_remain_bounded_and_failure_can_reload(site, browse_folder, browser):
    for number in range(600):
        (browse_folder / f'book-{number:04d}.txt').touch()
    client = client_for(site, prefix=PREFIX)
    page = browser.new_page(viewport={'width': 390, 'height': 844})
    requests = []
    page.on('request', lambda request: requests.append(request.url) if '/api/files?' in request.url else None)
    route_site(page, client)
    page.goto('http://recoll.test' + PREFIX + '/files?' + urlencode({'path': str(browse_folder)}))
    wait_loaded(page)
    assert len(requests) == 1 and page.locator('.files-row').count() == 100
    names = set(page.locator('.files-name').all_text_contents())
    for number in range(2, 7):
        page.get_by_role('button', name='下一页', exact=True).click()
        playwright_api.expect(page.locator('[data-files-count]')).to_have_text(f'第 {number} 批 · 本页 100 项')
        assert len(requests) == number and page.locator('.files-row').count() == 100
        playwright_api.expect(page.locator('.files-row').first).to_be_in_viewport()
        playwright_api.expect(page.locator('#files-heading')).to_be_focused()
        batch = set(page.locator('.files-name').all_text_contents())
        assert not names.intersection(batch)
        names.update(batch)
    page.wait_for_timeout(150)
    assert len(requests) == 6 and len(names) == 600
    page.get_by_role('button', name='下一页', exact=True).click()
    playwright_api.expect(page.locator('.files-status')).to_have_text('已到目录末尾，没有更多可显示的条目。')
    assert page.locator('.files-row').count() == 0
    page.get_by_role('button', name='重新加载目录', exact=True).click()
    wait_loaded(page)

    def fail_once(route):
        page.unroute('**/api/files?**', fail_once)
        route.fulfill(status=503, content_type='application/json', body=json.dumps({'message': '测试：目录暂时不可用'}))

    page.route('**/api/files?**', fail_once)
    page.get_by_role('button', name='下一页', exact=True).click()
    playwright_api.expect(page.locator('.files-status')).to_have_text('测试：目录暂时不可用')
    assert page.locator('.files-row').count() == 0
    page.get_by_role('button', name='重试', exact=True).click()
    playwright_api.expect(page.locator('[data-files-count]')).to_have_text('第 1 批 · 本页 100 项')
    assert page.locator('.files-row').count() == 100


def test_late_directory_response_cannot_overwrite_new_navigation(site, browse_folder, browser):
    slow, fast = browse_folder / 'slow', browse_folder / 'fast'
    slow.mkdir()
    fast.mkdir()
    (slow / 'old.txt').touch()
    (fast / 'current.txt').touch()
    client = client_for(site, prefix=PREFIX)
    page = browser.new_page()
    # Keep the old transport alive to exercise the response generation check as
    # well as AbortController, even when a server has already accepted a request.
    page.add_init_script('''const originalFetch = window.fetch;
        window.fetch = (url, options = {}) => { const {signal, ...rest} = options; return originalFetch(url, rest); };''')
    route_site(page, client)
    pending = []

    def hold_slow(route):
        query = parse_qs(urlsplit(route.request.url).query)
        if query.get('path') == [str(slow)]:
            pending.append(route)
        else:
            route.fallback()

    page.route('**/api/files?**', hold_slow)
    page.goto('http://recoll.test' + PREFIX + '/files?' + urlencode({'path': str(browse_folder)}))
    wait_loaded(page)
    page.locator('.files-list').get_by_role('link', name='slow', exact=True).click()
    assert len(pending) == 1
    page.locator('.files-list').get_by_role('link', name='fast', exact=True).click()
    playwright_api.expect(page.locator('#files-heading')).to_have_text('fast')
    pending[0].fulfill(content_type='application/json', body=json.dumps(listing(client, slow)))
    page.wait_for_timeout(100)
    assert page.locator('#files-heading').inner_text() == 'fast'
    assert page.locator('.files-name').all_text_contents() == ['current.txt']
    assert parse_qs(urlsplit(page.url).query)['path'] == [str(fast)]
