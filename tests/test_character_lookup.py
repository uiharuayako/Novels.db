import json
from hashlib import md5
import shlex
import shutil
import sqlite3
import subprocess
import sys
import time
import zlib
from types import SimpleNamespace
from urllib.parse import parse_qs, parse_qsl, urlencode, urlsplit
from zipfile import ZipFile

import pytest
from webtest import TestApp, Upload

from accounts import ValidationError
from character_lookup import PRESETS, indexed_documents, parse_wordlist, search_terms
from test_webui_integration import REPOSITORY, _site, changed_query, client_for, identity, web_reader_data


@pytest.fixture
def lookup_site(tmp_path, monkeypatch, request):
    pytest.importorskip('recoll.recoll')
    pytest.importorskip('xapian')

    books = tmp_path / 'books'
    for directory in ('能天使-only-directory', 'other'):
        (books / directory).mkdir(parents=True)
    for relative, body in {
        'a.txt': '这篇只写神里。文字附带ABCDEF、quote:("x")。',
        'b.txt': '这篇只写绫华。',
        'c.txt': '神里绫华和绫华。能天使能天使去找蕾缪乐。',
        '蕾缪乐.txt': '这篇的正文里没有角色名。',
        '能天使-only-directory/empty.txt': '只有父目录命中。',
        'other/a.txt': '绫华来到异乡。',
        'unmatched.txt': '没有目标词，仍可从文件夹模式阅读。',
        '历史小说.txt': '这位公子从外乡来。后来他还讲了阿贾克斯的故事。',
        'filtered.html': '<p>达达利亚</p>',
        '日常.txt': '她弹了一曲钢琴，窗外红花开了。少女拿起木偶，让仆人送了茶。',
        '干员红豆.txt': '这是先锋干员红豆的资料。',
        '琴团长.txt': '琴·古恩希尔德今天守护蒙德。',
        '红的档案.txt': '干员「红」已经归队，Projekt Red 收到了任务。',
        '晚餐.txt': '毛利小五郎在北斗星下喝加了砂糖的茶。她点了布丁，转眼却化为乌有，只剩镜花水月。',
        '远航.txt': '五郎大将与北斗船长见面，炼金术士砂糖也在船上。',
        '罗德岛.txt': '干员布丁、干员乌有和干员水月回到罗德岛。',
        '临光家书.txt': '玛莉娅·临光和玛恩纳·临光分享了家里的消息。',
        '耀骑士.txt': '玛嘉烈·临光启程回到卡西米尔。',
        '塑心档案.txt': '阿尔图罗·吉亚洛正在演奏。',
        '拉特兰来信.txt': '费德里科·吉亚洛寄出了一封信。',
    }.items():
        (books / relative).write_text(body, encoding='utf-8')
    with ZipFile(books / 'chapters.zip', 'w') as archive:
        archive.writestr('one.txt', '能天使在这一章')
        archive.writestr('two.txt', '蕾缪乐在这一章')
    config = tmp_path / 'source-config'
    config.mkdir()
    index = tmp_path / 'index'
    store_text = getattr(request, 'param', 1)
    (config / 'recoll.conf').write_text(
        f'topdirs = {books}\ndbdir = {index}\nloglevel = 1\nindexStoreDocText = {store_text}\n')
    subprocess.run(['recollindex', '-c', str(config), '-z'], check=True, timeout=45, capture_output=True)
    for number in range(52):
        (books / f'页测-{number:02d}.txt').write_text('只在文件名中命中。', encoding='utf-8')
    yield from _site(tmp_path, monkeypatch, SimpleNamespace(books=books, index=index))


def upload_wordlist(client, payload, target='', status=303):
    return client.post('/character-lookup/upload', {
        'csrf': identity(client)['csrf'], 'wordlist': Upload('characters.json', payload), 'target': target,
    }, status=status)


def lookup_url(location):
    parts = urlsplit(location)
    return parts.path.removeprefix('/library') + ('?' + parts.query if parts.query else '')


def wait_for_status(client, location, desired):
    deadline = time.monotonic() + 20
    while time.monotonic() < deadline:
        response = client.get(lookup_url(location))
        if desired in response.html.select_one('[role=status]').get_text():
            return response
        time.sleep(0.05)
    pytest.fail(response.html.select_one('[role=status]').get_text())


def test_presets_use_the_upload_contract():
    wordlists = [parse_wordlist(path.read_bytes()) for path in sorted(PRESETS.glob('*.json'))]
    assert [wordlist['work'] for wordlist in wordlists] == ['明日方舟', '原神']
    assert all('terms' in entry and all(len(term) > 1 for term in entry['terms'])
               for wordlist in wordlists for entry in wordlist['characters'])
    arknights, genshin = ({entry['name']: entry['terms'] for entry in wordlist['characters']} for wordlist in wordlists)
    assert {'蕾缪乐', '新约能天使'} <= set(arknights['能天使'])
    assert {'神里绫华', '神里', '绫华'} <= set(genshin['神里绫华'])
    assert {'达达利亚', '少年阿贾克斯'} <= set(genshin['达达利亚'])
    assert not {'公子', '阿贾克斯'} & set(genshin['达达利亚'])
    assert '红' not in arknights['红'] and '红干员' in arknights['红']
    assert {'琴团长', '琴·古恩希尔德'} <= set(genshin['琴']) and '琴' not in genshin['琴']


def test_explicit_terms_and_legacy_aliases():
    def parse(entry):
        return parse_wordlist(json.dumps(
            dict(version=1, work='样例', characters=[dict(id='red', name='红', **entry)])
        ).encode())['characters'][0]

    assert search_terms(parse({'terms': [' 琴 ', '琴']})) == ['琴']
    assert search_terms(parse({'aliases': ['红', '红干员']})) == ['红', '红干员']
    for invalid in ([], [''], '红', [None]):
        with pytest.raises(ValidationError, match=r'characters\[0\]\.terms'):
            parse({'terms': invalid})


@pytest.mark.parametrize('lookup_site', [0, 1], indirect=True)
def test_upload_literal_union_and_txt_directory_reader(lookup_site):
    alice = client_for(lookup_site, prefix='/library')
    bob = client_for(lookup_site, 'bob', prefix='/library')
    example = json.loads(alice.get('/character-lookup/example').text)
    example['characters'].extend([
        dict(id='ayaka', name='神里绫华', aliases=['神里', '绫华']),
        dict(id='ayato', name='神里绫人', aliases=['神里', '绫人']),
        dict(id='literal', name='ABC', aliases=['quote:("x")']),
        dict(id='paging', name='页测'),
        dict(id='zero', name='未命中名字'),
    ])
    payload = json.dumps(example, ensure_ascii=False).encode()
    upload_wordlist(alice, b'{"version": 2}', status=400)
    first = upload_wordlist(alice, payload)
    identifier = parse_qs(urlsplit(first.location).query)['id'][0]
    bob.get(lookup_url(first.location), status=404)
    upload_wordlist(bob, payload, target=identifier, status=404)
    upload_wordlist(alice, payload, target='arknights', status=404)
    TestApp(lookup_site.app).get(lookup_url(first.location), status=302)
    page = wait_for_status(alice, first.location, '可用')
    assert [heading.get_text(strip=True) for heading in page.html.select('li h3')] == [
        '页测· 52 个文件', '神里绫华· 4 个文件', '能天使· 3 个文件', '神里绫人· 2 个文件', 'ABC· 1 个文件', '未命中名字· 0 个文件',
    ]
    filtered = alice.get(lookup_url(first.location) + '&' + urlencode({'q': '蕾缪乐'}))
    assert [item.get_text() for item in filtered.html.select('li h3 a')] == ['能天使']
    angel = alice.get(lookup_url(filtered.html.select_one('li h3 a')['href']))
    assert {item.get_text() for item in angel.html.select('li h3')} == {'c.txt', 'chapters.zip', '蕾缪乐.txt'}
    assert {item.h3.get_text(): item.select('p')[1].get_text() for item in angel.html.select('li')} == {
        'c.txt': '命中词 能天使、蕾缪乐',
        'chapters.zip': '命中词 能天使、蕾缪乐',
        '蕾缪乐.txt': '命中词 蕾缪乐',
    }
    paging = alice.get(lookup_url(page.html.find('a', string='页测')['href']))
    second_page = alice.get(lookup_url(paging.html.find('a', string='下一页')['href']))
    assert len(paging.html.select('li h3')) == 50
    assert [heading.get_text() for heading in second_page.html.select('li h3')] == ['页测-50.txt', '页测-51.txt']
    ayaka = alice.get(lookup_url(page.html.find('a', string='神里绫华')['href']))
    assert [item.get_text() for item in ayaka.html.select('li h3')].count('a.txt') == 2
    card = next(item for item in ayaka.html.select('li') if item.select_one('h3').get_text() == 'c.txt')
    link, = card.select('a')
    assert link.get_text() == '读此文件'
    bob.get(lookup_url(link['href']), status=404)
    reader_url = alice.get(lookup_url(link['href']), status=303).location
    pairs = dict(parse_qsl(urlsplit(reader_url).query))
    reader = alice.get(lookup_url(reader_url))
    assert reader.html.select_one('a[aria-label="返回词库速查"]')['href'] == pairs['return_to']
    _, data = web_reader_data(alice, reader)
    directory = data['directory']
    assert directory['items'][directory['currentIndex']]['name'] == 'c.txt'
    assert 'unmatched.txt' in {item['name'] for item in directory['items']}
    config_file = lookup_site.config / 'recoll.conf'
    config_file.write_text(lookup_site.base_config + f'dbdir = {lookup_site.root / "unavailable-index"}\n')
    failed = upload_wordlist(alice, payload, target=identifier)
    old_result = wait_for_status(alice, failed.location, '失败')
    assert '神里绫华· 4 个文件' in [heading.get_text(strip=True) for heading in old_result.html.select('li h3')]
    config_file.write_text(lookup_site.base_config)
    (lookup_site.books / 'c.txt').unlink()
    replacement = upload_wordlist(alice, payload, target=identifier)
    rebuilt = wait_for_status(alice, replacement.location, '可用')
    assert '神里绫华· 3 个文件' in [heading.get_text(strip=True) for heading in rebuilt.html.select('li h3')]
    alice.get(lookup_url(card.select_one('a')['href']), status=404)


def test_lookup_open_tracks_folder_indexes_but_preserves_reader_ids(lookup_site, monkeypatch):
    site = lookup_site
    monkeypatch.delenv('RECOLL_WEBUI_FOLDER_CONFDIRS', raising=False)
    alice = client_for(site, prefix='/library')
    bob = client_for(site, 'bob', prefix='/library')
    payload = json.dumps(dict(version=1, work='范围测试', characters=[dict(id='ayaka', name='绫华')])).encode()

    def upload_and_list():
        url = lookup_url(upload_wordlist(alice, payload).location)
        board = wait_for_status(alice, url, '可用')
        detail = alice.get(lookup_url(board.html.find('a', string='绫华')['href']))
        links = {row.h3.get_text(): lookup_url(row.a['href']) for row in detail.html.select('li')}
        assert set(links) == {'a.txt', 'b.txt', 'c.txt'}
        return url, links

    def read_book(url):
        _, data = web_reader_data(alice, alice.get(lookup_url(url)))
        return data['book']

    def search_ids():
        results = alice.get('/results', {'query': '绫华', 'page': 0})
        books = (read_book(link['href']) for link in results.html.select('.search-result .app-result-primary'))
        return {book['name']: book['documentId'] for book in books}

    def check_reader(links, ids):
        for name, link in links.items():
            book = read_book(alice.get(link, status=303).location)
            assert book['documentId'] == ids[name]
            assert '绫华' in alice.get(lookup_url(book['url'])).text

    old_url, old_links = upload_and_list()
    original = search_ids()
    assert original.keys() == old_links.keys()
    check_reader(old_links, original)

    # Keep the single index intact so the original links can be checked again.
    child = site.books / 'other'
    child_conf = site.root / 'child-config'
    child_conf.mkdir()
    (child_conf / 'recoll.conf').write_text(f'topdirs = {child}\nindexstemminglanguages = english\n')
    config = site.config / 'recoll.conf'
    split = site.base_config.replace(str(site.root / 'index'), str(site.root / 'main-index'))
    config.write_text(split + f'skippedPaths = {child}\n')
    for conf in (site.config, child_conf):
        subprocess.run(['recollindex', '-c', str(conf)], check=True, capture_output=True, timeout=45)
    monkeypatch.setenv('RECOLL_WEBUI_FOLDER_CONFDIRS', shlex.quote(str(child_conf)))
    new_url, new_links = upload_and_list()
    assert search_ids() == original
    check_reader(new_links, original)
    bob.get(new_links['a.txt'], status=404)
    old_version = parse_qs(urlsplit(old_links['a.txt']).query)['version'][0]
    alice.get(changed_query(new_links['a.txt'], version=old_version), status=404)
    alice.get(old_url, status=404)
    alice.get(old_links['a.txt'], status=404)

    config.write_text(site.base_config)
    monkeypatch.delenv('RECOLL_WEBUI_FOLDER_CONFDIRS')
    alice.get(new_url, status=404)
    alice.get(old_url)
    check_reader(old_links, original)


def test_maintenance_prewarms_without_a_web_request(lookup_site):
    result = subprocess.run([
        sys.executable, str(REPOSITORY / 'manage.py'), '--db', lookup_site.store.path,
        'rebuild-character-lookup', '-c', str(lookup_site.config),
    ], capture_output=True, text=True, timeout=30)
    assert result.returncode == 0, result.stderr
    assert json.loads(result.stdout) == {'rebuilt': True}
    client = client_for(lookup_site)
    board = client.get('/character-lookup?id=arknights&' + urlencode({'q': '蕾缪乐'}))
    assert board.html.select_one('li h3').get_text(strip=True) == '能天使· 3 个文件'
    board = client.get('/character-lookup?id=genshin&' + urlencode({'q': '达达利亚'}))
    assert board.html.select_one('li h3').get_text(strip=True) == '达达利亚· 1 个文件'
    detail = client.get(board.html.find('a', string='达达利亚')['href'])
    assert [item.get_text() for item in detail.html.select('li h3')] == ['filtered.html']
    with sqlite3.connect(lookup_site.store.path) as connection:
        assert connection.execute("SELECT 1 FROM sqlite_master WHERE name='lookup_hits'").fetchone() is None
    assert len(list(lookup_site.root.glob('app.sqlite3.lookup/*/*.sqlite3'))) == 2


def test_preset_names_are_labels_and_uploads_can_search_a_single_character(lookup_site):
    client = client_for(lookup_site)
    for preset, name, filename in [
        ('genshin', '琴', '琴团长.txt'),
        ('arknights', '红', '红的档案.txt'),
    ]:
        board = wait_for_status(client, '/character-lookup?' + urlencode(dict(id=preset, q=name)), '可用')
        detail = client.get(board.html.find('a', string=name)['href'])
        assert [item.get_text() for item in detail.html.select('li h3')] == [filename]

    payload = json.dumps(dict(version=1, work='自定义', characters=[
        dict(id='single', name='自定义角色', terms=['红']),
    ])).encode()
    uploaded = upload_wordlist(client, payload)
    board = wait_for_status(client, uploaded.location, '可用')
    detail = client.get(board.html.find('a', string='自定义角色')['href'])
    assert {item.get_text() for item in detail.html.select('li h3')} == {'日常.txt', '干员红豆.txt', '红的档案.txt'}


def test_presets_match_specific_names_and_ignore_ambiguous_fragments(lookup_site):
    client = client_for(lookup_site)
    for preset, expected in [
        ('genshin', {'五郎': '远航.txt', '北斗': '远航.txt', '砂糖': '远航.txt'}),
        ('arknights', {
            '布丁': '罗德岛.txt', '乌有': '罗德岛.txt', '水月': '罗德岛.txt',
            '临光': '耀骑士.txt', '瑕光': '临光家书.txt',
            '塑心': '塑心档案.txt', '送葬人': '拉特兰来信.txt',
        }),
    ]:
        wait_for_status(client, '/character-lookup?' + urlencode(dict(id=preset)), '可用')
        for name, filename in expected.items():
            search = client.get('/character-lookup?' + urlencode(dict(id=preset, q=name)))
            detail = client.get(search.html.find('a', string=name)['href'])
            assert [item.get_text() for item in detail.html.select('li h3')] == [filename]


def test_prune_missing_without_reopening_index(lookup_site):
    client = client_for(lookup_site)
    preset = '/character-lookup?id=arknights'
    board = wait_for_status(client, preset, '可用')
    detail_url = board.html.find('a', string='能天使')['href']
    detail = client.get(detail_url)
    assert len(detail.html.select('li h3')) == 3
    (lookup_site.books / 'c.txt').unlink()
    shutil.move(lookup_site.root / 'index', lookup_site.root / 'offline-index')
    detail = client.get(detail_url)
    assert len(detail.html.select('li h3')) == 2
    assert client.get(preset).html.find('a', string='能天使').parent.get_text(strip=True) == '能天使· 2 个文件'
    (lookup_site.books / '蕾缪乐.txt').unlink()
    result = subprocess.run([
        sys.executable, str(REPOSITORY / 'manage.py'), '--db', lookup_site.store.path,
        'rebuild-character-lookup', '-c', str(lookup_site.config), '--prune-missing',
    ], capture_output=True, text=True, timeout=30)
    assert result.returncode == 0, result.stderr
    assert json.loads(result.stdout)['removed_cached_files'] >= 1
    assert [item.get_text() for item in client.get(detail_url).html.select('li h3')] == ['chapters.zip']


def test_scoped_search_preserves_recoll_filter(lookup_site):
    config = lookup_site.config / 'recoll.conf'
    config.write_text(lookup_site.base_config + 'webui_queryfrag = ext:txt\n')
    client = client_for(lookup_site)
    board = wait_for_status(client, '/character-lookup?id=genshin', '可用')
    assert board.html.find('a', string='达达利亚').parent.get_text(strip=True) == '达达利亚· 0 个文件'


def test_presets_publish_with_invalid_bytes_in_stored_body(lookup_site):
    import xapian

    dbdir = str(lookup_site.root / 'index')
    index = xapian.WritableDatabase(dbdir, xapian.DB_OPEN)
    target = lookup_site.books / 'unmatched.txt'
    try:
        term = next(index.allterms(b'Q' + bytes(target))).term
        key = md5(term).digest()
        if not index.get_metadata(key):
            key = f'{next(index.postlist(term)).docid:010d}'
        assert index.get_metadata(key)
        indexed_body = '能天使'.encode() + b'\xf8' + '达达利亚'.encode()
        index.set_metadata(key, zlib.compress(indexed_body))
        index.commit()
    finally:
        index.close()
    # Recoll's own Python binding varies in how it replaces invalid bytes.
    # Check the text actually supplied to the application's matcher.
    options = dict(confdir=str(lookup_site.config), dbdir=dbdir, extra_dbs=[], queryfrag='')
    assert [body for path, body, *_ in indexed_documents(options) if path == str(target)] == ['能天使\\xf8达达利亚']

    client = client_for(lookup_site)
    for preset, name in [('arknights', '能天使'), ('genshin', '达达利亚')]:
        board = wait_for_status(client, f'/character-lookup?id={preset}', '可用')
        detail = client.get(board.html.find('a', string=name)['href'])
        card = detail.html.find('h3', string='unmatched.txt').parent
        assert f'命中词 {name}' in card.get_text()

