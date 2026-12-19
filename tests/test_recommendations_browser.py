"""Recommendation actions and layout through the real mounted application."""
import os
from pathlib import Path
import shutil
from uuid import uuid4

import pytest

from test_webui_integration import (
    recoll_index, site, client_for, book_for, post_json, progress_body,
)
from test_app_experience_browser import route_site, PREFIX
from test_leaderboard import add_file

sync_playwright = pytest.importorskip('playwright.sync_api').sync_playwright
ROOT = Path(__file__).resolve().parents[1]


@pytest.mark.parametrize('width', [1280, 390, 320])
def test_recommendation_controls_and_refresh(site, width):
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
        assert page.locator('#daily-recommendations .app-recommendation-card').count() > 0
        page.locator('#library-query').fill('sharedgalaxy')
        page.get_by_role('button', name='搜索文库', exact=True).click()
        page.wait_for_url('**/results?**')
        toggle = page.locator('.app-recommendation-toggle')
        assert toggle.get_attribute('aria-pressed') == 'true'
        toggle.click()
        page.wait_for_function("document.querySelector('.app-recommendation-toggle').getAttribute('aria-pressed') === 'false'")
        assert site.store.list_recommendations(site.alice['id']) == []
        page.reload()
        assert toggle.get_attribute('aria-pressed') == 'false'
        toggle.click()
        page.wait_for_function("document.querySelector('.app-recommendation-toggle').getAttribute('aria-pressed') === 'true'")
        page.goto('http://recoll.test' + PREFIX + '/')
        assert '继续阅读' not in page.locator('main').inner_text()
        cards = page.locator('#today-books article')
        assert cards.count() == 5
        refresh = page.get_by_role('button', name='换一批搜索推荐')
        assert refresh.count() == 0
        page.get_by_role('button', name='排行榜推荐').click()
        assert cards.count() == 0 and page.get_by_role('status').is_visible()
        page.get_by_role('button', name='搜索推荐', exact=True).click()
        assert cards.count() == 1 and cards.get_attribute('data-search') == '1'
        random = page.get_by_role('button', name='随机推荐')
        random.click()
        daily_ids = cards.evaluate_all('nodes => nodes.map(node => node.dataset.documentId)')
        assert len(set(daily_ids)) == 5

        # The selected filter and the redirected form share a fragment, so wait for the new page.
        def loaded(response):
            return response.request.is_navigation_request() and response.status == 200

        with page.expect_response(loaded):
            page.get_by_role('button', name='换一批', exact=True).click()
        page.wait_for_url('**/#random-recommendations')
        assert random.get_attribute('aria-pressed') == 'true'
        changed = cards.evaluate_all('nodes => nodes.map(node => node.dataset.documentId)')
        assert set(changed) == set(daily_ids)
        daily_ids = changed

        unsaved = cards.locator('form').filter(has=page.locator('button[aria-pressed="false"]')).first
        document_id = unsaved.locator('[name="document_id"]').input_value()
        with page.expect_response(loaded):
            unsaved.get_by_role('button').click()
        page.wait_for_url('**/#random-recommendations')
        assert random.get_attribute('aria-pressed') == 'true'
        page.get_by_role('button', name='搜索推荐', exact=True).click()
        card = page.locator(f'#today-books [data-document-id="{document_id}"]')
        assert card.count() == 1
        with page.expect_response(loaded):
            card.get_by_role('button').click()
        page.wait_for_url('**/#search-recommendations')
        assert card.count() == 0 and cards.count() == 1
        assert page.locator('.app-section-count').text_content() == '5'
        extra = [add_file(site, client, f'pool/{i}/book-{i}.txt')['id'] for i in range(7)]
        site.store.add_recommendations(site.alice['id'], extra, 'sharedgalaxy')
        for count, item in enumerate(extra, 2):
            for _ in range(count):
                site.store.record_reading_open(item, uuid4().hex)
        page.reload()
        assert cards.count() == 6
        for _ in range(2):
            with page.expect_request(lambda request: request.is_navigation_request() and '/library/?' in request.url):
                refresh.click()
            page.wait_for_load_state()
            assert cards.count() == 6
        random.click()
        assert cards.evaluate_all('nodes => nodes.map(node => node.dataset.documentId)') == daily_ids
        page.get_by_role('button', name='排行榜推荐').click()
        assert cards.evaluate_all('nodes => nodes.map(node => node.dataset.documentId)') == extra[:0:-1]
        assert refresh.is_hidden()
        page.get_by_role('button', name='全部', exact=False).first.click()
        combined = cards.evaluate_all('nodes => nodes.map(node => node.dataset.documentId)')
        assert len(combined) == len(set(combined)) == int(page.locator('.app-section-count').text_content())
        assert set(daily_ids + extra[:0:-1]) <= set(combined)
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        previews = ROOT / '.tmp/ux-previews'
        previews.mkdir(parents=True, exist_ok=True)
        page.screenshot(path=str(previews / f'recommendations-{width}.png'), full_page=True)
        cover = cards.first.locator('.app-book-cover')
        cover.scroll_into_view_if_needed()
        box = cover.bounding_box()
        page.mouse.click(box['x'] + box['width'] / 2, box['y'] + box['height'] / 2)
        page.wait_for_url('**/reader?**')
        assert page.get_by_role('link', name='返回每日推荐').count() == 1
        assert not errors, errors
        browser.close()


def test_recommendation_forms_without_javascript(site):
    chromium = os.environ.get('RECOLL_TEST_CHROMIUM') or shutil.which('chromium')
    if not chromium:
        pytest.skip('Chromium is required')
    client = client_for(site, prefix=PREFIX)
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(headless=True, executable_path=chromium, args=['--no-sandbox'])
        page = browser.new_page(java_script_enabled=False, viewport={'width': 390, 'height': 844})
        route_site(page, client)
        page.goto('http://recoll.test' + PREFIX + '/')
        page.locator('#library-query').fill('sharedgalaxy')
        page.get_by_role('button', name='搜索文库', exact=True).click()
        page.wait_for_url('**/results?**')
        page.get_by_role('button', name='移出搜索推荐', exact=True).click()
        page.wait_for_url('**/results?**')
        page.get_by_role('button', name='加入搜索推荐', exact=True).wait_for(state='visible')
        assert site.store.list_recommendations(site.alice['id']) == []
        page.get_by_role('button', name='加入搜索推荐', exact=True).click()
        page.wait_for_url('**/results?**')
        assert len(site.store.list_recommendations(site.alice['id'])) == 1
        browser.close()
