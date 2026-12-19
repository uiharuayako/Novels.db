"""Use real Recoll, account sessions and mounted WSGI forms to check the app UI."""
from pathlib import Path
import os
import shutil
from urllib.parse import urlencode, urlsplit

import pytest

from test_webui_integration import (
    recoll_index, site, client_for, book_for, identity, post_json, progress_body,
    post_form, local_url,
)

sync_playwright = pytest.importorskip('playwright.sync_api').sync_playwright
ROOT = Path(__file__).resolve().parents[1]
PREFIX = '/library'


def route_site(page, client):
    def handler(route):
        request = route.request
        parsed = urlsplit(request.url)
        path = parsed.path.removeprefix(PREFIX)
        if path.startswith('/static/'):
            source = ROOT / path.lstrip('/')
            if not source.is_file():
                return route.fulfill(status=404, body='')
            mime = 'text/css' if source.suffix == '.css' else 'text/javascript' if source.suffix in ('.js', '.mjs') else 'application/octet-stream'
            return route.fulfill(content_type=mime, body=source.read_bytes())
        target = path + ('?' + parsed.query if parsed.query else '')
        if request.method == 'POST':
            headers = {'Content-Type': request.headers.get('content-type', '')}
            if 'x-csrf-token' in request.headers:
                headers['X-CSRF-Token'] = request.headers['x-csrf-token']
            response = client.post(target, params=request.post_data or '', headers=headers, expect_errors=True)
        else:
            response = client.get(target, expect_errors=True)
        headers = {'Content-Type': response.content_type + '; charset=utf-8'}
        if response.location:
            headers['Location'] = response.location
        route.fulfill(status=response.status_int, headers=headers, body=response.body)
    page.route('**/*', handler)


def test_reader_font_survives_book_account_and_legacy_data_changes(site):
    chromium = os.environ.get('RECOLL_TEST_CHROMIUM') or shutil.which('chromium')
    if not chromium:
        pytest.skip('Chromium is required')
    origin = 'http://recoll.test' + PREFIX
    font_key = 'recoll-reader:fontSize'
    alice = client_for(site, prefix=PREFIX)
    bob = client_for(site, username='bob', prefix=PREFIX)
    first, second = (origin + '/reader?' + urlencode({'document_id': book_for(alice, query)['documentId']})
                     for query in ('alphatoken', 'betatoken'))
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(headless=True, executable_path=chromium, args=['--no-sandbox'])
        context = browser.new_context()
        page = context.new_page()
        route_site(page, alice)
        page.goto(origin + '/account')
        page.evaluate("(key) => { localStorage.setItem(key, '26'); document.cookie='perpage=40'; }", font_key)
        page.reload()
        page.locator('#legacy-import-preferences').check()
        with page.expect_request('**/api/account/import') as sent:
            page.locator('#legacy-import-submit').click()
        assert sent.value.post_data_json['preferences'] == {'perpage': 40}
        page.get_by_text('导入已完成', exact=False).wait_for()
        assert page.evaluate('key => localStorage.getItem(key)', font_key) == '26'
        assert identity(alice)['settings']['preferences'] == {'perpage': 40}
        page.evaluate("document.cookie='perpage=30'")
        page.reload()
        page.once('dialog', lambda dialog: dialog.accept())
        page.locator('#legacy-delete').click()
        page.locator('#legacy-import').wait_for(state='hidden')
        assert page.evaluate('key => localStorage.getItem(key)', font_key) == '26'

        def assert_font(page, size):
            page.wait_for_function('''size => document.querySelector('#reader-font-size').textContent === size
              && [...document.querySelectorAll('#page-area iframe')].some(frame => frame.contentDocument?.body
                && frame.contentWindow.getComputedStyle(frame.contentDocument.body).fontSize === size)''', arg=size)

        page.goto(first)
        assert_font(page, '26px')
        page.locator('#reader-toggle-settings').click()
        page.locator('#reader-font-increase').click()
        assert_font(page, '28px')
        page.reload()
        assert_font(page, '28px')
        page.goto(second)
        assert_font(page, '28px')
        other_tab = context.new_page()
        route_site(other_tab, alice)
        other_tab.goto(first)
        assert_font(other_tab, '28px')
        other_tab.locator('#reader-toggle-settings').click()
        other_tab.locator('#reader-theme').select_option('dark')
        page.wait_for_function("() => document.querySelector('#reader-app').dataset.theme === 'dark'")
        assert_font(page, '28px')
        page.reload()
        assert page.locator('#reader-app').get_attribute('data-theme') == 'dark'
        other_tab.close()
        page.close()
        page = context.new_page()
        route_site(page, bob)
        page.goto(first)
        assert_font(page, '28px')
        fresh = browser.new_page()
        route_site(fresh, alice)
        fresh.goto(first)
        assert_font(fresh, '20px')
        assert 'font_size' not in identity(alice)['settings']['preferences']
        assert 'font_size' not in identity(bob)['settings']['preferences']
        fresh.add_init_script("""Object.defineProperty(window, 'localStorage', {
          get() { throw new DOMException('Storage blocked', 'SecurityError'); }
        });""")
        fresh.reload()
        assert_font(fresh, '20px')
        fresh.locator('#reader-toggle-settings').click()
        fresh.locator('#reader-font-increase').click()
        assert_font(fresh, '22px')
        fresh.get_by_text('字号尚未保存：Storage blocked', exact=True).wait_for()
        browser.close()


@pytest.mark.parametrize('width', [1280, 390, 320])
def test_search_reading_entry_and_responsive_chrome(site, width):
    chromium = os.environ.get('RECOLL_TEST_CHROMIUM') or shutil.which('chromium')
    if not chromium:
        pytest.skip('Chromium is required')
    client = client_for(site, prefix=PREFIX)
    book = book_for(client)
    post_json(client, '/api/reader/open', {'handle': book['openHandle']})
    post_json(client, '/api/reader/progress/' + book['documentId'], progress_body(client, book))
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(headless=True, executable_path=chromium, args=['--no-sandbox'])
        page = browser.new_page(viewport={'width': width, 'height': 900}, is_mobile=width < 700, has_touch=width < 700)
        errors = []
        page.on('pageerror', lambda error: errors.append(str(error)))
        route_site(page, client)
        page.goto('http://recoll.test' + PREFIX + '/')
        assert page.locator('.account-nav [aria-current=page]').text_content() == '发现文档'
        assert page.get_by_role('heading', name='继续阅读').count() == 0
        assert page.locator('.app-reading-progress, .app-continue-card').count() == 0
        assert page.locator('.app-home-heading a').get_attribute('href') == PREFIX + '/bookshelf'
        page.locator('#main-content').focus()
        page.keyboard.press('/')
        assert page.locator('#library-query').evaluate('node => node === document.activeElement')
        page.locator('#library-query').fill('sharedgalaxy')
        page.keyboard.press('/')
        assert page.locator('#library-query').input_value() == 'sharedgalaxy/'
        page.locator('#library-query').fill('sharedgalaxy')
        page.locator('.app-search-filters > summary').click()
        page.locator('#search-before').click()
        calendar = page.locator('.date_selector:visible')
        calendar.wait_for(state='visible')
        page.wait_for_timeout(200)
        box = calendar.bounding_box()
        assert box['x'] >= 0 and box['x'] + box['width'] <= width
        assert box['y'] >= 0 and box['y'] < 900
        calendar.locator('td.selectable_day').first.click()
        assert page.locator('#search-before').input_value()
        badge = page.locator('.app-filter-count')
        assert badge.is_visible() and badge.text_content() == '1'
        page.locator('#search-before').fill('')
        assert badge.is_hidden()
        page.keyboard.press('Tab')
        page.locator('#search-sort').select_option('filename')
        page.locator('#search-order').select_option('1')
        assert badge.text_content() == '2'
        page.get_by_role('button', name='搜索文库').click()
        page.wait_for_url('**/results?**')
        assert page.locator('#found b').text_content() == '3'
        assert page.locator('#search-sort').input_value() == 'filename'
        assert page.locator('#search-order').input_value() == '1'
        assert badge.is_visible() and badge.text_content() == '2'
        assert page.locator('.app-search-filters').evaluate('node => node.open')
        assert page.locator('.search-result-title').count() == 1
        assert '/library/results?' in page.locator('.pages a').first.get_attribute('href')
        assert page.locator('.search-result-links > a').first.is_visible()
        page.locator('.shelf-toggle').click()
        page.wait_for_function("document.querySelector('.shelf-toggle').dataset.onShelf === '1'")
        assert page.locator('.app-shelf-status').text_content() == '已加入我的书架。'
        page.locator('.app-result-more > summary').click()
        assert page.get_by_role('link', name='下载文档', exact=True).is_visible()
        page.keyboard.press('Escape')
        assert not page.locator('.app-result-more').evaluate('node => node.open')
        assert page.locator('.app-result-more > summary').evaluate('node => node === document.activeElement')
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        screenshots = ROOT / '.tmp/ux-previews'
        screenshots.mkdir(parents=True, exist_ok=True)
        page.screenshot(path=str(screenshots / f'results-{width}.png'), full_page=True)
        page.goto('http://recoll.test' + PREFIX + '/')
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        page.screenshot(path=str(screenshots / f'home-{width}.png'), full_page=True)
        page.goto('http://recoll.test' + PREFIX + '/settings')
        assert page.get_by_role('heading', name='搜索设置').is_visible()
        assert page.locator('form[action="/library/set"] input[name="csrf"]').get_attribute('value')
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        assert not errors, errors
        browser.close()


@pytest.mark.parametrize('width', [1280, 390, 320])
def test_history_replays_date_filters_without_creating_calendars(site, width):
    chromium = os.environ.get('RECOLL_TEST_CHROMIUM') or shutil.which('chromium')
    if not chromium:
        pytest.skip('Chromium is required')
    client = client_for(site, prefix=PREFIX)
    dates = {'after': '2000-01-01', 'before': '2100-01-01'}
    response = post_form(client, '/search', {'query': 'sharedgalaxy', **dates}, status=303)
    client.get(local_url(response.location).removeprefix(PREFIX))
    book = book_for(client)
    post_json(client, '/api/reader/open', {'handle': book['openHandle']})
    post_json(client, '/api/reader/progress/' + book['documentId'], progress_body(client, book))
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(headless=True, executable_path=chromium, args=['--no-sandbox'])
        page = browser.new_page(viewport={'width': width, 'height': 900}, is_mobile=width < 700, has_touch=width < 700)
        errors = []
        page.on('pageerror', lambda error: errors.append(str(error)))
        route_site(page, client)
        page.goto('http://recoll.test' + PREFIX + '/')
        page.locator('.app-sidebar-toggle').click()
        page.get_by_role('link', name='历史记录', exact=True).click()
        page.wait_for_url('**/history')
        reading = page.get_by_role('region', name='最近阅读')
        assert reading.get_by_role('heading', name=book['title']).is_visible()
        assert reading.locator('time[datetime]').is_visible()
        assert reading.locator('progress').get_attribute('value') == '37.5'
        assert reading.get_by_role('link', name='继续阅读').get_attribute('href') == PREFIX + '/reader?' + urlencode({
            'document_id': book['documentId'], 'return_to': PREFIX + '/history',
        })
        assert page.locator('main a[href*="tab=progress"], main a[href*="tab=saved"]').count() == 0
        menu = reading.locator('summary')
        menu.focus()
        menu.press('Enter')
        assert reading.get_by_role('button', name='清除进度').is_visible()
        page.keyboard.press('Escape')
        assert menu.evaluate('el => el === document.activeElement && !el.parentElement.open')
        title = reading.get_by_role('heading', name=book['title'])
        title.scroll_into_view_if_needed()
        box = title.bounding_box()
        page.mouse.click(box['x'] + box['width'] / 2, box['y'] + box['height'] / 2)
        page.wait_for_url('**/reader?**')
        page.get_by_role('link', name='返回历史记录').click()
        page.wait_for_url('**/history')
        menu.click()
        with page.expect_response(lambda r: r.request.is_navigation_request() and r.status == 200):
            reading.get_by_role('button', name='移除最近阅读').click()
        assert reading.get_by_role('heading', name=book['title']).count() == 0
        reading.get_by_role('link', name='查看仅保留进度的书').click()
        page.wait_for_url('**/history?tab=saved')
        assert page.get_by_role('heading', name=book['title']).is_visible()
        assert page.locator('main progress').get_attribute('value') == '37.5'
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        page.locator('main').get_by_role('link', name='历史记录').click()
        page.wait_for_url('**/history')
        search = page.get_by_role('region', name='搜索历史')
        assert search.get_by_role('heading', name='sharedgalaxy').is_visible()
        replay = search.locator('form').filter(has=page.locator('input[name="replay_id"]'))
        assert replay.count() == 1
        for name, value in dates.items():
            assert replay.locator(f'input[type="hidden"][name="{name}"]').input_value() == value
        assert page.locator('.date_selector, .jdpicker_w').count() == 0
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        replay.get_by_role('button', name='重新搜索').click()
        page.wait_for_url('**/results?**')
        assert page.locator('#found b').text_content() == '3'
        for name, value in dates.items():
            assert page.locator(f'#search-{name}').input_value() == value
        assert not errors, errors
        browser.close()


def test_search_empty_state_and_no_script_forms(site):
    chromium = os.environ.get('RECOLL_TEST_CHROMIUM') or shutil.which('chromium')
    if not chromium:
        pytest.skip('Chromium is required')
    client = client_for(site, prefix=PREFIX)
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(headless=True, executable_path=chromium, args=['--no-sandbox'])
        page = browser.new_page(java_script_enabled=False, viewport={'width': 390, 'height': 844})
        route_site(page, client)
        page.goto('http://recoll.test' + PREFIX + '/')
        page.get_by_label('搜索文档全文').fill('missingdocumentzzzz')
        page.get_by_role('button', name='搜索文库').click()
        page.wait_for_url('**/results?**')
        assert page.locator('#found b').text_content() == '0'
        assert page.get_by_role('heading', name='还没有找到匹配的文档').is_visible()
        page.get_by_role('link', name='修改搜索词').click()
        assert page.locator('#library-query').input_value() == 'missingdocumentzzzz'
        assert page.locator('#library-query').evaluate('el => el === document.activeElement')
        page.get_by_text('筛选与排序', exact=False).first.click()
        assert page.get_by_label('所在文件夹').is_visible()
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        browser.close()
