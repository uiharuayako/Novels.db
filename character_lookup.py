"""Persistent character lookup jobs and literal search over the Recoll library."""
import fcntl
from contextlib import contextmanager
from hashlib import md5
import json
import logging
import os
from pathlib import Path
import sqlite3
import subprocess
import sys
import tempfile
import threading
import time
import uuid
import zlib

from accounts import ConflictError, NotFound, Store, ValidationError


MAX_UPLOAD = 512 * 1024
PRESETS = Path(__file__).with_name('wordlists')
SCHEMA = (
    """CREATE TABLE IF NOT EXISTS lookup_libraries (
        scope TEXT NOT NULL, id TEXT NOT NULL, owner TEXT REFERENCES users(id) ON DELETE CASCADE,
        pending TEXT NOT NULL, published TEXT, status TEXT NOT NULL, updated REAL, error TEXT,
        PRIMARY KEY(scope, id)
    )""",
)
RESULT_SCHEMA = """
CREATE TABLE meta (payload TEXT NOT NULL, updated REAL NOT NULL);
CREATE TABLE files (id INTEGER PRIMARY KEY, root TEXT NOT NULL, relative TEXT NOT NULL,
                    UNIQUE(root, relative));
CREATE TABLE hits (character INTEGER NOT NULL, file INTEGER NOT NULL, terms INTEGER NOT NULL,
                   PRIMARY KEY(character, file)) WITHOUT ROWID;
"""


def search_terms(character):
    if 'terms' in character:
        return character['terms']
    return [character['name'], *character.get('aliases', [])]


def parse_wordlist(raw):
    def label(value, field, limit=120):
        if not isinstance(value, str) or not value.strip() or len(value.strip()) > limit:
            raise ValidationError(f'{field} 须为 1–{limit} 字的文本。')
        value = value.strip()
        if any(ord(char) < 32 or 0xD800 <= ord(char) <= 0xDFFF for char in value):
            raise ValidationError(f'{field} 含无效字符。')
        return value

    if len(raw) > MAX_UPLOAD:
        raise ValidationError('词库文件不能超过 512 KiB。')
    try:
        data = json.loads(raw.decode('utf-8-sig'))
    except (UnicodeError, ValueError, RecursionError) as error:
        raise ValidationError('请上传 UTF-8 编码的 JSON 文件。') from error
    if not isinstance(data, dict) or type(data.get('version')) is not int or data['version'] != 1:
        raise ValidationError('version 须为整数 1。')
    work = label(data.get('work'), 'work')
    entries = data.get('characters')
    if not isinstance(entries, list) or not 1 <= len(entries) <= 2000:
        raise ValidationError('characters 须为包含 1–2000 个角色的数组。')
    characters = []
    identifiers = set()
    term_count = 0
    for index, entry in enumerate(entries):
        field = f'characters[{index}]'
        if not isinstance(entry, dict):
            raise ValidationError(f'{field} 须为对象。')
        identifier = label(entry.get('id'), field + '.id', 80)
        if identifier in identifiers:
            raise ValidationError(f'{field}.id 重复。')
        identifiers.add(identifier)
        name = label(entry.get('name'), field + '.name')
        character = dict(id=identifier, name=name)
        if 'terms' in entry:
            terms = entry['terms']
            if not isinstance(terms, list) or not 1 <= len(terms) <= 33:
                raise ValidationError(f'{field}.terms 须为含 1–33 项的字符串数组。')
            character['terms'] = list(dict.fromkeys(label(term, field + '.terms') for term in terms))
        else:
            aliases = entry.get('aliases', [])
            if not isinstance(aliases, list) or len(aliases) > 32:
                raise ValidationError(f'{field}.aliases 须为最多含 32 项的字符串数组。')
            aliases = list(dict.fromkeys(label(alias, field + '.aliases') for alias in aliases))
            character['aliases'] = [alias for alias in aliases if alias != name]
        term_count += len(search_terms(character))
        characters.append(character)
    if term_count > 10000:
        raise ValidationError('每个词库最多包含 10000 个检索词。')
    return dict(version=1, work=work, characters=characters)


class LookupStore:
    def __init__(self, store):
        self.store = store
        self.initialized = False

    def initialize(self):
        if not self.initialized:
            with self.store._connection(write=True) as connection:
                for statement in SCHEMA:
                    connection.execute(statement)
                connection.execute(
                    """UPDATE lookup_libraries SET published=NULL,status='queued',updated=NULL,error=NULL
                       WHERE published IS NOT NULL AND json_extract(published, '$.cache_version') IS NULL""")
            self.initialized = True

    def seed(self, scope):
        self.initialize()
        with self.store._connection() as connection:
            existing = {row['id']: row['pending'] for row in connection.execute(
                'SELECT id,pending FROM lookup_libraries WHERE scope=? AND owner IS NULL', (scope,))}
        for path in sorted(PRESETS.glob('*.json')):
            payload = json.dumps(parse_wordlist(path.read_bytes()), ensure_ascii=False)
            if payload != existing.get(path.stem):
                with self.store._connection(write=True) as connection:
                    connection.execute(
                        """INSERT INTO lookup_libraries (scope,id,pending,status) VALUES (?,?,?,'queued')
                           ON CONFLICT(scope,id) DO UPDATE SET pending=excluded.pending,status='queued',error=NULL
                           WHERE pending<>excluded.pending AND status<>'running'""", (scope, path.stem, payload))

    def result_path(self, scope, identifier):
        return Path(self.store.path + '.lookup') / scope / (identifier + '.sqlite3')

    @contextmanager
    def result(self, scope, identifier, write=False):
        path = self.result_path(scope, identifier)
        path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        with open(path.with_suffix('.lock'), 'a+b') as lock:
            fcntl.flock(lock, fcntl.LOCK_EX if write else fcntl.LOCK_SH)
            connection = sqlite3.connect(path.as_uri() + ('?mode=rw' if write else '?mode=ro'), uri=True)
            connection.row_factory = sqlite3.Row
            try:
                with connection:
                    yield connection
            finally:
                connection.close()

    def upload(self, scope, owner, wordlist, target=None):
        self.initialize()
        payload = json.dumps(wordlist, ensure_ascii=False)
        with self.store._connection(write=True) as connection:
            if target:
                row = connection.execute(
                    'SELECT status FROM lookup_libraries WHERE scope=? AND id=? AND owner=?',
                    (scope, target, owner)).fetchone()
                if not row:
                    raise NotFound('找不到可替换的词库。')
                if row['status'] in ('queued', 'running'):
                    raise ConflictError('该词库正在预搜索，完成后可以替换。')
                connection.execute(
                    "UPDATE lookup_libraries SET pending=?,status='queued',error=NULL WHERE scope=? AND id=?",
                    (payload, scope, target))
                return target
            count = connection.execute(
                'SELECT count(*) FROM lookup_libraries WHERE scope=? AND owner=?', (scope, owner)).fetchone()[0]
            if count >= 20:
                raise ValidationError('已达到每个账号 20 个词库的上限，可以替换已有词库。')
            identifier = uuid.uuid4().hex
            connection.execute(
                """INSERT INTO lookup_libraries (scope,id,owner,pending,status)
                   VALUES (?,?,?,?,'queued')""", (scope, identifier, owner, payload))
            return identifier

    def libraries(self, connection, scope, owner):
        return connection.execute(
            """SELECT id, owner, status, updated, error, published IS NOT NULL AS available,
                      json_extract(coalesce(published, pending), '$.work') AS work
               FROM lookup_libraries WHERE scope=? AND (owner IS NULL OR owner=?)
               ORDER BY owner IS NOT NULL, CASE id WHEN 'genshin' THEN 0 ELSE 1 END, work, id""",
            (scope, owner)).fetchall()

    def page(self, scope, owner, identifier, character, search, page):
        with self.store._connection() as connection:
            libraries = [dict(row) for row in self.libraries(connection, scope, owner)]
        library = next((item for item in libraries if not identifier or item['id'] == identifier), None)
        if library is None:
            raise NotFound('找不到此词库。')
        result = dict(libraries=libraries, library=library, characters=[], selected=None, files=[], more=False)
        if not library['available']:
            return result
        with self.result(scope, library['id']) as connection:
            meta = connection.execute('SELECT payload,updated FROM meta').fetchone()
            payload = json.loads(meta['payload'])
            library.update(work=payload['work'], updated=meta['updated'])
            characters = payload['characters']
            for entry in characters:
                entry['terms'] = search_terms(entry)
            if character:
                index = next((index for index, entry in enumerate(characters) if entry['id'] == character), None)
                if index is None:
                    raise NotFound('找不到此角色。')
                selected = characters[index]
                terms = selected['terms']
                files = [dict(row) for row in connection.execute(
                    """SELECT files.*, hits.terms FROM hits JOIN files ON files.id=hits.file
                       WHERE hits.character=? ORDER BY files.root,files.relative LIMIT 50 OFFSET ?""",
                    (index, (page - 1) * 50))]
                for row in files:
                    row['matched'] = [term for bit, term in enumerate(terms) if row['terms'] & (1 << bit)]
                result.update(selected=selected, files=files, more=page * 50 < selected['count'])
            else:
                search = search.casefold()
                result['characters'] = sorted(
                    (entry for entry in characters if any(search in name.casefold()
                                                          for name in [entry['name'], *entry['terms']])),
                    key=lambda entry: (-entry['count'], entry['name'], entry['id']))
        return result

    def hit(self, scope, owner, library, identifier, character, version):
        with self.store._connection() as connection:
            visible = connection.execute(
                """SELECT 1 FROM lookup_libraries WHERE scope=? AND id=? AND published IS NOT NULL
                   AND (owner IS NULL OR owner=?)""", (scope, library, owner)).fetchone()
        if visible:
            with self.result(scope, library) as connection:
                meta = connection.execute('SELECT payload FROM meta WHERE updated=?', (version,)).fetchone()
                if meta:
                    characters = json.loads(meta['payload'])['characters']
                    index = next((index for index, entry in enumerate(characters) if entry['id'] == character), None)
                    row = connection.execute(
                        """SELECT files.root,files.relative FROM files JOIN hits ON hits.file=files.id
                           WHERE hits.character=? AND files.id=?""", (index, identifier)).fetchone()
                    if row:
                        return row
        raise NotFound('此结果已不可用，请返回词库速查刷新列表。')

    def prune(self, scope, library, candidates=None, version=None):
        if candidates is None:
            with self.result(scope, library) as connection:
                version = connection.execute('SELECT updated FROM meta').fetchone()[0]
                candidates = self.missing_files(connection.execute('SELECT id,root,relative FROM files'))
        else:
            candidates = self.missing_files(candidates)
        if not candidates:
            return 0
        with self.result(scope, library, write=True) as connection:
            meta = connection.execute('SELECT payload, updated FROM meta').fetchone()
            if version is not None and float(version) != meta['updated']:
                return 0
            payload = json.loads(meta['payload'])
            for item in candidates:
                identifier = item['id']
                for row in connection.execute('SELECT character FROM hits WHERE file=?', (identifier,)):
                    payload['characters'][row['character']]['count'] -= 1
                connection.execute('DELETE FROM hits WHERE file=?', (identifier,))
                connection.execute('DELETE FROM files WHERE id=?', (identifier,))
            connection.execute('UPDATE meta SET payload=?', (json.dumps(payload, ensure_ascii=False),))
            return len(candidates)

    @staticmethod
    def missing_files(candidates):
        missing = []
        roots = {}
        for item in candidates:
            root = item['root']
            if root not in roots:
                roots[root] = os.path.isdir(root)
            if roots[root]:
                try:
                    os.stat(os.path.join(root, item['relative']))
                except (FileNotFoundError, NotADirectoryError):
                    missing.append(item)
        return missing

    def prune_all(self, scope):
        self.initialize()
        with self.store._connection() as connection:
            libraries = connection.execute(
                'SELECT id FROM lookup_libraries WHERE scope=? AND published IS NOT NULL', (scope,)).fetchall()
        return sum(self.prune(scope, row['id']) for row in libraries)

    def refresh(self, scope):
        self.seed(scope)
        presets = [(json.dumps(parse_wordlist(path.read_bytes()), ensure_ascii=False), scope, path.stem)
                   for path in PRESETS.glob('*.json')]
        with self.store._connection(write=True) as connection:
            connection.execute(
                """UPDATE lookup_libraries SET status='queued',error=NULL
                   WHERE scope=? AND status NOT IN ('queued','running')""", (scope,))
            connection.executemany(
                """UPDATE lookup_libraries SET pending=?
                   WHERE scope=? AND id=? AND status='queued'""", presets)

    def kick(self, scope, config, wait=False):
        with self.store._connection() as connection:
            if not connection.execute(
                "SELECT 1 FROM lookup_libraries WHERE scope=? AND status IN ('queued','running') LIMIT 1",
                (scope,)).fetchone():
                return False
        descriptor = os.open(self.store.path + '.lookup-' + scope + '.lock', os.O_CREAT | os.O_RDWR, 0o600)
        try:
            try:
                fcntl.flock(descriptor, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError:
                if wait:
                    raise ConflictError('当前文库已有预搜索进程，待其完成后再执行重建。')
                return False
            options = dict(confdir=config['confdir'], dirs=config['dirs'], dbdir=config['lookup_dbdir'],
                           extra_dbs=[os.fsdecode(path) for path in config.get('extradbs') or []],
                           queryfrag=config.get('queryfrag') or '')
            child = subprocess.Popen(
                [sys.executable, str(Path(__file__).resolve()), self.store.path, scope,
                 str(descriptor), json.dumps(options)], pass_fds=(descriptor,))
        finally:
            os.close(descriptor)
        if wait:
            if child.wait():
                raise RuntimeError('词库构建失败，请检查服务日志或词库状态。')
        else:
            threading.Thread(target=child.wait, daemon=True).start()
        return True


def file_key(path, roots):
    path = os.path.realpath(path)
    for root in roots:
        if os.path.commonpath((root, path)) == root:
            relative = os.path.relpath(path, root)
            if not any(part.startswith('.') for part in relative.split(os.sep)):
                try:
                    relative.encode('utf-8')
                except UnicodeEncodeError:
                    return None
                if os.path.isfile(path) and os.access(path, os.R_OK):
                    return root, relative
            return None
    return None


def indexed_documents(options):
    """Stream Recoll v1 index records in document-ID order, with Recoll API for scoped queries.

    Recoll stores zlib text under the binary MD5 of the document's unique term.
    Older v1 indexes can use the zero-padded document ID as the metadata key.
    Decode stored strings the same way as Recoll's Python Doc attributes.
    """
    from recoll import recoll, rclconfig
    import xapian

    locations = [options['dbdir'], *options['extra_dbs']]
    indexes = [xapian.Database(location) for location in locations]
    configuration = rclconfig.RclConfig(options['confdir'])
    translations = [Path(confdir, 'ptrans') for confdir in configuration.cdirs]
    standard_scope = options['queryfrag'].strip() in ('', '-mime:inode/directory')
    if (not standard_scope or any(path.is_file() and path.stat().st_size for path in translations)
            or any(index.get_metadata('RCL_IDX_VERSION_KEY') != b'1' for index in indexes)):
        database = recoll.connect(options['confdir'], extra_dbs=[os.fsencode(path) for path in options['extra_dbs']])
        query = database.query()
        query.execute(options['queryfrag'], stemming=0, fetchtext=True)
        for document in query:
            url = document.getbinurl()
            if url.startswith(b'file://') and document.mtype != 'inode/directory':
                yield os.fsdecode(url[7:]), document.text, int(document.dbytes or 0), document
        return

    for location, index in zip(locations, indexes):
        stores_text = b'storetext=1' in index.get_metadata('RCL_IDX_DESCRIPTOR_KEY').splitlines()
        prefix = b':Q:' if next(index.allterms(b':Q:'), None) is not None else b'Q'
        extractor_db = None
        for posting in index.postlist(''):
            document = index.get_document(posting.docid)
            fields = dict(line.split(b'=', 1) for line in document.get_data().split(b'\n') if b'=' in line)
            url = fields.get(b'url', b'')
            if fields.get(b'mtype') == b'inode/directory' or not url.startswith(b'file://'):
                continue
            path = os.fsdecode(url[7:])
            size = int(fields.get(b'dbytes') or 0)
            if not size:
                yield path, '', 0, None
                continue
            compressed = b''
            if stores_text:
                term = document.termlist().skip_to(prefix)
                if term and term.term.startswith(prefix):
                    compressed = index.get_metadata(md5(term.term).digest())
                if not compressed:
                    compressed = index.get_metadata(f'{posting.docid:010d}')
            if compressed:
                yield path, zlib.decompress(compressed).decode('utf-8', 'backslashreplace'), size, None
            else:
                if extractor_db is None:
                    confdir = next((conf for conf in set(options['dirs'].values())
                                    if conf != options['confdir'] and recoll_dbdir(conf) == location),
                                   options['confdir'])
                    extractor_db = recoll.connect(confdir)
                source = extractor_db.doc()
                source.setbinurl(bytearray(url))
                source.mtype = fields.get(b'mtype', b'').decode('utf-8', 'backslashreplace')
                source.ipath = fields.get(b'ipath', b'').decode('utf-8', 'backslashreplace')
                source.origcharset = fields.get(b'origcharset', b'').decode('utf-8', 'backslashreplace')
                yield path, '', size, source


def recoll_dbdir(confdir):
    from recoll import rclconfig

    return os.fsdecode(rclconfig.RclConfig(confdir).getDbDir())


def collect_hits(options, jobs, connections):
    from ahocorasick import Automaton
    from recoll import rclextract

    references = {}
    payloads = {}
    for job in jobs:
        library = job['id']
        payloads[library] = json.loads(job['pending'])
        for index, character in enumerate(payloads[library]['characters']):
            for bit, term in enumerate(search_terms(character)):
                references.setdefault(term, []).append((library, index, 1 << bit))
    matcher = Automaton()
    for term in references:
        matcher.add_word(term, term)
    matcher.make_automaton()
    roots = sorted({os.path.realpath(path) for path in options['dirs']}, key=lambda root: (-len(root), root))
    pending_path = None
    pending_terms = set()

    def record(path, found):
        key = file_key(path, roots) if found else None
        if not key:
            return
        per_library = {}
        for term in found:
            for library, character, mask in references[term]:
                matches = per_library.setdefault(library, {})
                matches[character] = matches.get(character, 0) | mask
        for library, matches in per_library.items():
            connection = connections[library]
            connection.execute('INSERT OR IGNORE INTO files(root,relative) VALUES (?,?)', key)
            identifier = connection.execute('SELECT id FROM files WHERE root=? AND relative=?', key).fetchone()[0]
            connection.executemany(
                """INSERT INTO hits VALUES (?,?,?)
                   ON CONFLICT(character,file) DO UPDATE SET terms=hits.terms|excluded.terms""",
                ((character, identifier, mask) for character, mask in sorted(matches.items())))

    def matches(value):
        return {term for _, term in matcher.iter(value)}

    def walk_error(error):
        raise error

    restricted = options['queryfrag'].strip() not in ('', '-mime:inode/directory')
    if not restricted:
        for root in roots:
            for directory, children, files in os.walk(root, onerror=walk_error):
                children[:] = [child for child in children if not child.startswith('.')]
                for name in files:
                    if not name.startswith('.'):
                        record(os.path.join(directory, name), matches(name))

    for path, body, size, document in indexed_documents(options):
        if path != pending_path:
            if pending_path is not None:
                record(pending_path, pending_terms)
            pending_path = path
            pending_terms = matches(os.path.basename(path)) if restricted else set()
        if not body and size and file_key(path, roots):
            extracted = rclextract.Extractor(document).textextract(document.ipath)
            if not extracted or extracted.text is None:
                raise RuntimeError(f'Recoll 无法提取已索引正文：{path}')
            body = extracted.text
            if extracted.mimetype == 'text/html':
                from lxml import html
                tree = html.fromstring(body)
                for element in tree.xpath('//head|//script|//style'):
                    element.drop_tree()
                body = tree.text_content()
        if body:
            pending_terms.update(matches(body))
    if pending_path is not None:
        record(pending_path, pending_terms)
    return payloads


def build_jobs(store, scope, options, jobs):
    lookup = LookupStore(store)
    parent = lookup.result_path(scope, jobs[0]['id']).parent
    parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='build-', dir=parent) as directory:
        connections = {}
        try:
            for job in jobs:
                identifier = job['id']
                connection = sqlite3.connect(Path(directory, identifier))
                connections[identifier] = connection
                connection.execute('PRAGMA cache_size=-65536')
                connection.execute('PRAGMA journal_mode=OFF')
                connection.executescript(RESULT_SCHEMA)
            payloads = collect_hits(options, jobs, connections)
            published = {}
            for identifier, connection in connections.items():
                counts = dict(connection.execute('SELECT character,count(*) FROM hits GROUP BY character'))
                payload = payloads[identifier]
                for index, character in enumerate(payload['characters']):
                    character['count'] = counts.get(index, 0)
                updated = time.time()
                connection.execute('INSERT INTO meta VALUES (?,?)', (json.dumps(payload, ensure_ascii=False), updated))
                connection.execute('CREATE INDEX hits_file ON hits(file)')
                connection.commit()
                published[identifier] = (json.dumps(dict(work=payload['work'], cache_version=2), ensure_ascii=False), updated)
        finally:
            for connection in connections.values():
                connection.close()
        directory_fd = os.open(parent, os.O_RDONLY | os.O_DIRECTORY)
        try:
            for identifier, (metadata, updated) in published.items():
                path = lookup.result_path(scope, identifier)
                scratch = Path(directory, identifier)
                with scratch.open('rb') as completed:
                    os.fsync(completed.fileno())
                with open(path.with_suffix('.lock'), 'a+b') as lock:
                    fcntl.flock(lock, fcntl.LOCK_EX)
                    os.replace(scratch, path)
                    os.fsync(directory_fd)
                with store._connection(write=True) as connection:
                    connection.execute(
                        """UPDATE lookup_libraries SET published=?,status='ready',updated=?,error=NULL
                           WHERE scope=? AND id=?""", (metadata, updated, scope, identifier))
        finally:
            os.close(directory_fd)


def worker(store, scope, descriptor, options):
    failed = False
    logger = logging.getLogger(__name__)
    while True:
        with store._connection(write=True) as connection:
            jobs = connection.execute(
                """SELECT id,pending FROM lookup_libraries WHERE scope=? AND status IN ('queued','running')
                   ORDER BY owner IS NOT NULL, rowid LIMIT 4""", (scope,)).fetchall()
            if not jobs:
                fcntl.flock(descriptor, fcntl.LOCK_UN)
                return int(failed)
            connection.executemany("UPDATE lookup_libraries SET status='running' WHERE scope=? AND id=?",
                                   [(scope, job['id']) for job in jobs])
        try:
            started = time.monotonic()
            logger.info('Building character lookup for %s', ', '.join(job['id'] for job in jobs))
            build_jobs(store, scope, options, jobs)
            logger.info('Character lookup published in %.1fs', time.monotonic() - started)
        except Exception:
            logging.exception('Character lookup build failed')
            failed = True
            with store._connection(write=True) as connection:
                connection.executemany(
                    """UPDATE lookup_libraries SET status='failed',error=? WHERE scope=? AND id=?""",
                    [('读取文库或保存结果失败，请联系管理员查看服务日志。', scope, job['id']) for job in jobs])


if __name__ == '__main__':
    logging.basicConfig(level=logging.INFO)
    sys.exit(worker(Store(sys.argv[1]), sys.argv[2], int(sys.argv[3]), json.loads(sys.argv[4])))
