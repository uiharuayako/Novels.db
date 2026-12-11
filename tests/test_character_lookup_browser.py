import time

import pytest

from test_character_lookup import lookup_site
from test_file_browser_browser import browser, live_origin
from test_webui_integration import client_for


@pytest.fixture
def site(lookup_site):
    return lookup_site


@pytest.mark.parametrize('width', [390, 1280])
def test_browser_lookup_upload_and_read(site, browser, live_origin, width, tmp_path):
    client = client_for(site, prefix='/library')
    base = live_origin + '/library'
    page = browser.new_page(viewport={'width': width, 'height': 844})
    page.context.add_cookies([dict(name=cookie.name, value=cookie.value, url=base + '/')
                              for cookie in client.cookiejar])
    page.goto(base + '/')
    page.get_by_label('站点导航', exact=True).click()
    page.get_by_role('link', name='词库速查', exact=True).click()
    response = page.request.get(base + '/character-lookup/example')
    page.get_by_text('上传 JSON 词库', exact=True).click()
    page.locator('input[type=file]').set_input_files({
        'name': 'characters.json', 'mimeType': 'application/json', 'buffer': response.body(),
    })
    page.get_by_role('button', name='上传并预搜索').click()
    deadline = time.monotonic() + 20
    while time.monotonic() < deadline and '可用' not in page.get_by_role('status').inner_text():
        page.reload()
    page.get_by_role('link', name='能天使', exact=True).focus()
    page.keyboard.press('Enter')
    page.get_by_role('heading', name='能天使 · 3 个命中文件').wait_for()
    card = page.locator('li').filter(has=page.get_by_role('heading', name='c.txt', exact=True))
    card.get_by_role('link', name='读此文件', exact=True).click()
    page.frame_locator('#page-area iframe').get_by_text(
        '神里绫华和绫华。能天使能天使去找蕾缪乐。', exact=False).wait_for()
    if page.locator('#reader-toggle-toc').get_attribute('aria-expanded') == 'false':
        page.get_by_role('button', name='打开或收起阅读导航').click()
    page.locator('#reader-booklist').get_by_role('button', name='unmatched', exact=False).wait_for()
    if width < 700:
        page.locator('#reader-close-sidebar').click()
    page.get_by_role('link', name='返回词库速查').click()
    page.get_by_role('heading', name='能天使 · 3 个命中文件').wait_for()
    assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
    page.screenshot(path=str(tmp_path / f'character-lookup-{width}.png'), full_page=True)
    page.close()
