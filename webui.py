#{{{ imports
import os
import re
import bottle
import time
import sys
import datetime
import glob
import hashlib
import collections
import csv
import io
import mimetypes
import string
import subprocess
import tempfile
import threading
import shlex
import posixpath
import pickle
import zipfile
import sqlite3
import secrets
import random
from types import SimpleNamespace
from zoneinfo import ZoneInfo
from pathlib import Path
import xml.etree.ElementTree as ET
from html.parser import HTMLParser
from itertools import islice
from html import escape as html_escape, unescape as html_unescape
from urllib.parse import parse_qsl, urlencode, quote as urlquote, unquote as urlunquote, urlsplit
from recoll import recoll, rclextract, rclconfig
import account_web
from accounts import Store, ConflictError, NotFound, ValidationError, INTEGER_PREFERENCES, folder_name
from character_lookup import LookupStore, MAX_UPLOAD, parse_wordlist
from webui_data import ApplicationData, MARKUP_FORMATS, json_response, request_json
from shares import ShareLinks
from file_browser import DirectoryPager, CursorExpired, reader_paths
from index_refresh import IndexRefresh, configured_topdirs, effective_dbdir, explicit_config_param, index_absent

APP_ROOT = os.path.dirname(os.path.abspath(__file__))
bottle.TEMPLATE_PATH.insert(0, os.path.join(APP_ROOT, 'views'))
account_store = Store()
lookup_store = LookupStore(account_store)
file_pager = DirectoryPager()

def msg(s):
    print("%s" % s, file=sys.stderr)

# use ujson if avalaible (faster than built in json)
try:
    import ujson as json
except ImportError:
    import json
    #msg("ujson module not found, using (slower) built-in json module instead")

g_fscharset=sys.getfilesystemencoding()

g_tmpdir = os.getenv("RECOLL_TMPDIR")
if not g_tmpdir:
    g_tmpdir = os.getenv("TMPDIR")
    
#}}}
#{{{ settings
# settings defaults
DEFAULTS = {
    'context': 30,
    'stem': 1,
    'timefmt': '%c',
    'dirdepth': 2,
    'maxchars': 500,
    'maxresults': 500,
    'perpage': 500,
    'search_timeout': 30,
    'csvfields': 'filename title author size time mtype url',
    'title_link': 'download',
    'collapsedups': 0,
    'synonyms': "",
    'mounts': {
        # Override default links for directories.
        # Useful for rewriting links to access the files on a server.
        # If not specified, the url will be dir path prefixed with 'file://'.
        #
        # Path in recoll.conf   : Remote url
        # '/media/data/docs'    : 'https://media.server.com/docs',
        # '/var/www/data'       : 'file:///192.168.1.2/data',
    },
    "noresultlinks":  0,
    "logquery": 0,
    "shortenpaths": 1,
    "permlinks": 0,
    "res_permlink": 0,
}

READER_SUPPORTED_FORMATS = {
    "txt",
    "epub",
    "mobi",
    "azw",
    "azw3",
    "fb2",
    "chm",
    "docx",
    "md",
    "html",
    "htm",
    "xhtml",
    "xml",
    "mhtml",
    "pdf",
    "cbz",
    "cbr",
    "cbt",
    "cb7",
}

READER_FOLDER_SCAN_LIMIT = 1000
READER_DIRECTORY_PAGE_SIZE = 40
READER_TXT_CACHE_VERSION = 3
READER_TXT_CACHE_ROOT = os.path.join(g_tmpdir or tempfile.gettempdir(), "recoll-webui-reader", "txt")
READER_CHM_CACHE_ROOT = os.path.join(g_tmpdir or tempfile.gettempdir(), "recoll-webui-reader", "chm")
READER_EPUB_CACHE_ROOT = os.path.join(g_tmpdir or tempfile.gettempdir(), "recoll-webui-reader", "epub")
READER_MARKUP_CACHE_ROOT = Path(g_tmpdir or tempfile.gettempdir(), 'recoll-webui-reader', 'markup-v1')

# Number of "keyword in context" snippets kept in the in-process cache. Building a
# snippet re-reads and re-splits the whole source document, which dominates the cost
# of a search on large files. The exact same snippets are asked for again on page
# reloads, history navigation, and for duplicated results.
SNIPPET_CACHE_SIZE = 2048

# sort fields/labels
SORTS = [
    ("relevancyrating", "Relevancy"),
    ("mtime", "Date",),
    ("url", "Path"),
    ("filename", "Filename"),
    ("fbytes", "Size"),
    ("author", "Author"),
]

# doc fields
FIELDS = [
    # exposed by python api
    'abstract',
    'author',
    'collapsecount',
    'dbytes',
    'dmtime',
    'fbytes',
    'filename',
    'fmtime',
    'ipath',
    'keywords',
    'mtime',
    'mtype',
    'origcharset',
    'relevancyrating',
    'sig',
    'size',
    'title',
    'url',
    # calculated
    'label',
    'snippet',
    'time',
]
#}}}
#{{{  functions
#{{{  helpers
def select(ls, invalid=[None]):
    for value in ls:
        if value not in invalid:
            return value

def select_int(ls, default=0, invalid=[None], minimum=None):
    value = select(ls, invalid)
    if value in invalid:
        return default
    try:
        value = int(value)
    except (TypeError, ValueError):
        return default
    if minimum is not None and value < minimum:
        return minimum
    return value

def timestr(secs, fmt):
    # Just in case: we had a bug at some point inserting commas in the dmtime field.
    secs = secs.strip(',')
    if secs == '' or secs is None:
        secs = '0'
    t = time.localtime(int(secs))
    return time.strftime(fmt, t)

# Compute a file name used for an attachment 'filename' attribute. We don't know what the remote
# system would accept, so play it safe
_g_valid_filename_chars = "_-%s%s" % (string.ascii_letters, string.digits)
def normalise_filename(fn):
    out = ''.join(c if c in _g_valid_filename_chars else "_" for c in fn)
    return out

# Environment fetch for the cases where we don't care if unset or null
def safe_envget(varnm):
    try:
        return os.environ[varnm]
    except Exception as ex:
        return None

def normalize_file_path(path):
    if not path:
        return ""
    path = urlunquote(path)
    if path.startswith("file://"):
        path = path[len("file://") :]
    return os.path.realpath(path)

def normalize_reader_relpath(path):
    if not path:
        return ""
    parsed = urlsplit(str(path).strip().replace("\\", "/"))
    relpath = urlunquote(parsed.path or "").lstrip("/")
    parts = [part for part in relpath.split("/") if part not in ("", ".")]
    normalized = []
    for part in parts:
        if part == "..":
            if normalized:
                normalized.pop()
            continue
        normalized.append(part)
    relpath = "/".join(normalized)
    if parsed.query:
        relpath = f"{relpath}?{parsed.query}"
    if parsed.fragment:
        relpath = f"{relpath}#{parsed.fragment}"
    return relpath

def split_reader_relpath(path):
    normalized = normalize_reader_relpath(path)
    parsed = urlsplit(normalized)
    relpath = (parsed.path or "").lstrip("/")
    return relpath, parsed.query or "", parsed.fragment or ""

def build_reader_content_url(prefix, relpath=""):
    clean_relpath, query, fragment = split_reader_relpath(relpath)
    url = prefix.rstrip("/")
    if clean_relpath:
        url = f"{url}/{urlquote(clean_relpath, safe='/')}"
    else:
        url = f"{url}/"
    if query:
        url = f"{url}?{query}"
    if fragment:
        fragment_safe = "-._~!$&'()*+,;=:@/?"
        url = f"{url}#{urlquote(fragment, safe=fragment_safe)}"
    return url

class ChmTocParser(HTMLParser):
    def __init__(self):
        super().__init__()
        self.depth = 0
        self.current = None
        self.items = []

    def handle_starttag(self, tag, attrs):
        attrs = {key.lower(): value for key, value in attrs}
        tag = tag.lower()
        if tag == "ul":
            self.depth += 1
            return
        if tag == "object" and attrs.get("type", "").lower() == "text/sitemap":
            self.current = {}
            return
        if tag == "param" and self.current is not None:
            name = (attrs.get("name") or "").strip().lower()
            value = (attrs.get("value") or "").strip()
            if name and value:
                self.current[name] = value

    def handle_endtag(self, tag):
        tag = tag.lower()
        if tag == "object" and self.current is not None:
            label = self.current.get("name", "").strip()
            href = normalize_reader_relpath(self.current.get("local", ""))
            if label or href:
                if not label:
                    label = os.path.splitext(os.path.basename(urlsplit(href).path or ""))[0] or "Untitled"
                self.items.append({
                    "label": label,
                    "href": href,
                    "depth": max(0, self.depth - 1),
                })
            self.current = None
            return
        if tag == "ul" and self.depth > 0:
            self.depth -= 1

def parse_chm_hhp(path):
    metadata = {}
    in_options = False
    try:
        with open(path, "r", encoding="utf-8", errors="ignore") as handle:
            for raw_line in handle:
                line = raw_line.strip()
                if not line or line.startswith(";"):
                    continue
                if line.startswith("[") and line.endswith("]"):
                    in_options = line.strip().lower() == "[options]"
                    continue
                if not in_options or "=" not in line:
                    continue
                key, value = line.split("=", 1)
                key = key.strip().lower()
                value = value.strip()
                if key == "default topic":
                    metadata["default_topic"] = normalize_reader_relpath(value)
                elif key == "contents file":
                    metadata["contents_file"] = normalize_reader_relpath(value)
                elif key == "title":
                    metadata["title"] = value
    except OSError:
        return metadata
    return metadata

def parse_chm_toc(path):
    try:
        with open(path, "r", encoding="utf-8", errors="ignore") as handle:
            data = handle.read()
    except OSError:
        return []
    parser = ChmTocParser()
    parser.feed(data)
    return [item for item in parser.items if item.get("href")]

def chapter_cache_key(path):
    st = os.stat(path)
    payload = json.dumps(
        {
            "path": os.path.realpath(path),
            "mtime_ns": getattr(st, "st_mtime_ns", int(st.st_mtime * 1000000000)),
            "size": st.st_size,
        },
        sort_keys=True,
        separators=(",", ":"),
    )
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()

def get_epub_cache_paths(path):
    cache_key = chapter_cache_key(path)
    root = os.path.join(READER_EPUB_CACHE_ROOT, cache_key)
    return {
        "key": cache_key,
        "root": root,
        "manifest_path": os.path.join(root, "manifest.json"),
    }

def build_txt_cache_key(path):
    st = os.stat(path)
    payload = json.dumps(
        {
            "version": READER_TXT_CACHE_VERSION,
            "path": os.path.realpath(path),
            "mtime_ns": getattr(st, "st_mtime_ns", int(st.st_mtime * 1000000000)),
            "size": st.st_size,
        },
        sort_keys=True,
        separators=(",", ":"),
    )
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()

def get_txt_cache_paths(path):
    cache_key = build_txt_cache_key(path)
    root = os.path.join(READER_TXT_CACHE_ROOT, cache_key)
    return {
        "key": cache_key,
        "root": root,
        "manifest_path": os.path.join(root, "manifest.json"),
        "content_path": os.path.join(root, "content.bin"),
    }

def detect_txt_charset_bytes(raw):
    if raw.startswith(b"\xff\xfe\x00\x00"):
        return "utf-32-le"
    if raw.startswith(b"\x00\x00\xfe\xff"):
        return "utf-32-be"
    if raw.startswith(b"\xff\xfe"):
        return "utf-16-le"
    if raw.startswith(b"\xfe\xff"):
        return "utf-16-be"
    if raw.startswith(b"\xef\xbb\xbf"):
        return "utf-8-sig"
    try:
        raw.decode("utf-8", errors="strict")
        return "utf-8"
    except UnicodeDecodeError:
        return "gb18030"

def normalize_txt_bytes(raw):
    charset = detect_txt_charset_bytes(raw)
    text = raw.decode(charset, errors="replace")
    if text.startswith("\ufeff"):
        text = text[1:]
    return text.encode("utf-8"), "utf-8"

def split_txt_chunks(raw_bytes):
    target = 64 * 1024
    soft = 48 * 1024
    hard = 96 * 1024
    chunks = []
    start = 0
    total = len(raw_bytes)
    while start < total:
        if start + target >= total:
            end = total
        else:
            search_start = min(total, start + soft)
            search_end = min(total, start + hard)
            cut = -1
            for idx in range(search_end - 1, search_start - 1, -1):
                current = raw_bytes[idx:idx + 1]
                if current not in (b"\n", b"\r"):
                    continue
                cut = idx + 1
                if current == b"\r" and idx + 1 < total and raw_bytes[idx + 1:idx + 2] == b"\n":
                    cut = idx + 2
                break
            end = cut if cut > start else min(total, start + hard)
        while end < total and end > start and raw_bytes[end] & 0xC0 == 0x80:
            end -= 1
        if end <= start:
            end = min(total, start + hard)
        chunks.append({
            "index": len(chunks),
            "start": start,
            "end": end,
            "byteLength": max(0, end - start),
        })
        start = end
    return chunks

def build_txt_outline(raw_bytes, chunks):
    """Index headings while building the cached text, without a second browser download."""
    pattern = re.compile(r'^[ \t\u3000]*(第[〇零一二三四五六七八九十百千万两\d]+[章节卷部回篇][^\n]{0,70}|(?:chapter|part|book)\s+[\divxlcdm]+[^\n]{0,70}|序章|序言|前言|楔子|尾声|后记|附录)[ \t]*$', re.IGNORECASE | re.MULTILINE)
    toc = []
    for chunk in chunks:
        text = raw_bytes[chunk['start']:chunk['end']].decode('utf-8', errors='replace')
        text = text.replace('\r\n', '\n').replace('\r', '\n')
        for match in pattern.finditer(text):
            label = match.group(1).strip()
            # DOM ranges use UTF-16 code units, including for astral characters.
            offset = len(text[:match.start(1)].encode('utf-16-le')) // 2
            toc.append({'index': chunk['index'], 'label': label, 'depth': 0,
                        'textOffset': offset, 'query': label,
                        'matchLength': len(label.encode('utf-16-le')) // 2})
    return toc

def read_docx_text(path):
    word = '{http://schemas.openxmlformats.org/wordprocessingml/2006/main}'
    separators = {word + 'p': b'\n', word + 'tab': b'\t', word + 'br': b'\n', word + 'cr': b'\n',
                  word + 'drawing': '〔插图〕'.encode()}
    output = io.BytesIO()
    try:
        with zipfile.ZipFile(path) as archive, archive.open('word/document.xml') as source:
            if archive.getinfo('word/document.xml').file_size > 256 * 1024 * 1024:
                bottle.abort(413, 'DOCX 正文过大，请下载原文件')
            for _, element in ET.iterparse(source):
                if element.tag == word + 't' and element.text:
                    output.write(element.text.encode('utf-8'))
                elif element.tag in separators:
                    output.write(separators[element.tag])
                element.clear()
    except (KeyError, ET.ParseError, zipfile.BadZipFile) as exc:
        bottle.abort(422, f'DOCX 正文无法解析：{exc}')
    return output.getvalue()


def ensure_txt_cache(path, source_format='txt'):
    paths = get_txt_cache_paths(path)
    manifest_path = paths["manifest_path"]
    content_path = paths["content_path"]
    if os.path.isfile(manifest_path) and os.path.isfile(content_path):
        with open(manifest_path, "r", encoding="utf-8") as handle:
            manifest = json.load(handle)
        if manifest.get("path") == os.path.realpath(path):
            return manifest

    os.makedirs(READER_TXT_CACHE_ROOT, exist_ok=True)
    os.makedirs(paths["root"], exist_ok=True)
    if source_format == 'docx':
        raw, charset = read_docx_text(path), 'utf-8'
    else:
        with open(path, "rb") as handle:
            raw, charset = normalize_txt_bytes(handle.read())
    chunks = split_txt_chunks(raw)
    manifest = {
        "path": os.path.realpath(path),
        "size": os.path.getsize(path),
        "mtime": int(os.path.getmtime(path)),
        "charset": charset,
        "chunkSizeTarget": 64 * 1024,
        "chunkCount": len(chunks),
        "estimatedCharsPerChunk": 64 * 1024,
        "chunks": chunks,
        "toc": build_txt_outline(raw, chunks),
    }
    with tempfile.TemporaryDirectory(dir=paths['root']) as work:
        content = Path(work, 'content.bin')
        content.write_bytes(raw)
        content.replace(content_path)
        index = Path(work, 'manifest.json')
        index.write_text(json.dumps(manifest, ensure_ascii=False, separators=(',', ':')), encoding='utf-8')
        index.replace(manifest_path)
    return manifest

def xml_local_name(tag):
    if not tag:
        return ""
    if "}" in tag:
        return tag.rsplit("}", 1)[1]
    return tag

def epub_href_to_path(base_dir, href):
    href = (href or "").strip()
    if not href:
        return ""
    parts = urlsplit(href)
    if parts.scheme or parts.netloc:
        return ""
    relpath = parts.path or ""
    if not relpath:
        return ""
    joined = posixpath.normpath(posixpath.join(base_dir or "", relpath))
    if joined.startswith("../") or joined == "..":
        return ""
    if joined.startswith("./"):
        joined = joined[2:]
    if parts.query:
        joined = f"{joined}?{parts.query}"
    if parts.fragment:
        joined = f"{joined}#{parts.fragment}"
    return joined.lstrip("/")

def epub_href_to_zip_member(base_dir, href):
    href = (href or "").strip()
    if not href:
        return ""
    parts = urlsplit(href)
    if parts.scheme or parts.netloc:
        return ""
    relpath = parts.path or ""
    if not relpath:
        return ""
    joined = posixpath.normpath(posixpath.join(base_dir or "", relpath))
    if joined.startswith("../") or joined == "..":
        return ""
    return joined.lstrip("/")

def parse_epub_nav_items(container):
    items = []
    if container is None:
        return items
    for li in [child for child in list(container) if xml_local_name(child.tag).lower() == "li"]:
        label = ""
        href = ""
        for child in list(li):
            tag = xml_local_name(child.tag).lower()
            if tag == "a":
                label = " ".join("".join(child.itertext()).split())
                href = (child.get("href") or "").strip()
                if href:
                    break
        subitems = []
        for child in list(li):
            if xml_local_name(child.tag).lower() == "ol":
                subitems = parse_epub_nav_items(child)
                break
        if label or href:
            items.append({
                "label": label or os.path.splitext(os.path.basename(urlsplit(href).path or ""))[0] or "Untitled",
                "href": href,
                "subitems": subitems,
            })
    return items

def parse_epub_nav_toc(opf_dir, nav_member_name, zipf):
    if not nav_member_name:
        return []
    try:
        with zipf.open(nav_member_name) as handle:
            root = ET.parse(handle).getroot()
    except Exception:
        return []
    nav_candidates = []
    for elem in root.iter():
        if xml_local_name(elem.tag).lower() != "nav":
            continue
        epub_type = (elem.get("{http://www.idpf.org/2007/ops}type") or elem.get("epub:type") or elem.get("type") or "").lower()
        role = (elem.get("role") or "").lower()
        nav_candidates.append((("toc" in epub_type) or ("doc-toc" in epub_type) or (role == "doc-toc"), elem))
    selected = None
    for is_toc, elem in nav_candidates:
        if is_toc:
            selected = elem
            break
    if selected is None and nav_candidates:
        selected = nav_candidates[0][1]
    if selected is None:
        return []
    ol = None
    for child in list(selected):
        if xml_local_name(child.tag).lower() == "ol":
            ol = child
            break
    if ol is None:
        for child in selected.iter():
            if xml_local_name(child.tag).lower() == "ol":
                ol = child
                break
    if ol is None:
        return []
    items = parse_epub_nav_items(ol)
    normalized = []
    for item in items:
        href = epub_href_to_path(opf_dir, item.get("href", ""))
        if not href:
            continue
        normalized.append({
            "label": item.get("label", "Untitled"),
            "href": href,
            "subitems": item.get("subitems", []),
        })
    return normalized

def parse_epub_ncx_toc(opf_dir, ncx_member_name, zipf):
    if not ncx_member_name:
        return []
    try:
        with zipf.open(ncx_member_name) as handle:
            root = ET.parse(handle).getroot()
    except Exception:
        return []
    nav_map = None
    for elem in root.iter():
        if xml_local_name(elem.tag).lower() == "navmap":
            nav_map = elem
            break
    if nav_map is None:
        return []
    def parse_navpoints(container):
        out = []
        for navpoint in [child for child in list(container) if xml_local_name(child.tag).lower() == "navpoint"]:
            label = ""
            content = None
            for child in list(navpoint):
                tag = xml_local_name(child.tag).lower()
                if tag == "navlabel":
                    label = " ".join("".join(child.itertext()).split())
                elif tag == "content":
                    content = child
            href = epub_href_to_path(opf_dir, content.get("src", "") if content is not None else "")
            if href:
                out.append({
                    "label": label or os.path.splitext(os.path.basename(urlsplit(href).path or ""))[0] or "Untitled",
                    "href": href,
                    "subitems": parse_navpoints(navpoint),
                })
        return out
    return parse_navpoints(nav_map)

def ensure_epub_cache(path):
    paths = get_epub_cache_paths(path)
    manifest_path = paths["manifest_path"]
    if os.path.isfile(manifest_path):
        with open(manifest_path, "r", encoding="utf-8") as handle:
            return json.load(handle)

    os.makedirs(READER_EPUB_CACHE_ROOT, exist_ok=True)
    os.makedirs(paths["root"], exist_ok=True)
    try:
        with zipfile.ZipFile(path) as zipf:
            namelist = zipf.namelist()
            lower_names = {name.lower(): name for name in namelist}
            container_name = lower_names.get("meta-inf/container.xml")
            opf_name = ""
            opf_dir = ""
            if container_name:
                with zipf.open(container_name) as handle:
                    container_root = ET.parse(handle).getroot()
                ns = {"c": "urn:oasis:names:tc:opendocument:xmlns:container"}
                rootfile = container_root.find(".//c:rootfile", ns)
                if rootfile is not None:
                    opf_name = (rootfile.get("full-path") or "").strip()
            if not opf_name:
                opf_candidates = [name for name in namelist if name.lower().endswith(".opf")]
                opf_candidates.sort(key=lambda item: item.lower())
                if opf_candidates:
                    opf_name = opf_candidates[0]
            if not opf_name:
                raise RuntimeError("EPUB package document not found")
            opf_name = epub_href_to_zip_member("", opf_name)
            opf_dir = posixpath.dirname(opf_name)
            with zipf.open(opf_name) as handle:
                opf_root = ET.parse(handle).getroot()
            package_ns = opf_root.tag.split("}", 1)[0].strip("{") if "}" in opf_root.tag else ""
            ns = {
                "opf": package_ns or "http://www.idpf.org/2007/opf",
                "dc": "http://purl.org/dc/elements/1.1/",
            }
            manifest_items = {}
            nav_member = ""
            ncx_member = ""
            for item in opf_root.findall(".//opf:manifest/opf:item", ns):
                item_id = (item.get("id") or "").strip()
                href = (item.get("href") or "").strip()
                media_type = (item.get("media-type") or "").strip()
                properties = (item.get("properties") or "").strip()
                resolved = epub_href_to_zip_member(opf_dir, href)
                manifest_items[item_id] = {
                    "id": item_id,
                    "href": resolved,
                    "mediaType": media_type,
                    "properties": properties,
                }
                if "nav" in properties.split():
                    nav_member = resolved
                if media_type == "application/x-dtbncx+xml":
                    ncx_member = resolved
            spine = opf_root.find(".//opf:spine", ns)
            spine_items = []
            if spine is not None:
                toc_id = (spine.get("toc") or "").strip()
                if toc_id and toc_id in manifest_items and not ncx_member:
                    ncx_member = manifest_items[toc_id]["href"]
                for itemref in spine.findall("opf:itemref", ns):
                    idref = (itemref.get("idref") or "").strip()
                    manifest_item = manifest_items.get(idref)
                    if not manifest_item:
                        continue
                    href = manifest_item.get("href", "")
                    if not href:
                        continue
                    spine_items.append(manifest_item)
            toc_items = parse_epub_nav_toc(opf_dir, nav_member, zipf)
            if not toc_items:
                toc_items = parse_epub_ncx_toc(opf_dir, ncx_member, zipf)
            toc_index_by_href = {}
            def flatten_toc(items):
                out = []
                for item in items or []:
                    href = normalize_reader_relpath(item.get("href", ""))
                    if href and href not in toc_index_by_href:
                        toc_index_by_href[href] = item.get("label", "")
                    out.append(item)
                    out.extend(flatten_toc(item.get("subitems", [])))
                return out
            flatten_toc(toc_items)
            chapters = []
            for index, manifest_item in enumerate(spine_items):
                href = normalize_reader_relpath(manifest_item.get("href", ""))
                if not href:
                    continue
                label = toc_index_by_href.get(href) or os.path.splitext(os.path.basename(urlsplit(href).path or ""))[0] or f"第 {index + 1} 章"
                zip_member = epub_href_to_zip_member("", href)
                size = 0
                try:
                    size = zipf.getinfo(zip_member).file_size
                except Exception:
                    size = 0
                chapters.append({
                    "label": label,
                    "href": href,
                    "size": size,
                    "mediaType": manifest_item.get("mediaType", ""),
                })
            title = ""
            for child in opf_root.iter():
                if xml_local_name(child.tag).lower() == "title":
                    title = " ".join("".join(child.itertext()).split())
                    if title:
                        break
            if not title:
                title = os.path.splitext(os.path.basename(path))[0]
            manifest = {
                "cacheKey": paths["key"],
                "sourcePath": os.path.realpath(path),
                "title": title,
                "start_path": chapters[0]["href"] if chapters else "",
                "toc": toc_items,
                "chapters": chapters,
                "count": len(chapters),
            }
            with open(manifest_path, "w", encoding="utf-8") as handle:
                json.dump(manifest, handle, ensure_ascii=False, indent=2)
            return manifest
    except Exception:
        raise

def build_chm_cache_key(path):
    st = os.stat(path)
    payload = json.dumps(
        {
            "path": os.path.realpath(path),
            "mtime_ns": getattr(st, "st_mtime_ns", int(st.st_mtime * 1000000000)),
            "size": st.st_size,
        },
        sort_keys=True,
        separators=(",", ":"),
    )
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()

def get_chm_cache_paths(path):
    cache_key = build_chm_cache_key(path)
    root = os.path.join(READER_CHM_CACHE_ROOT, cache_key)
    return {
        "key": cache_key,
        "root": root,
        "files_root": os.path.join(root, "files"),
        "manifest_path": os.path.join(root, "manifest.json"),
    }

def remove_tree(path):
    if not os.path.isdir(path):
        return
    for dirpath, dirnames, filenames in os.walk(path, topdown=False):
        for filename in filenames:
            os.unlink(os.path.join(dirpath, filename))
        for dirname in dirnames:
            os.rmdir(os.path.join(dirpath, dirname))
    os.rmdir(path)

def resolve_existing_reader_path(root, relpath):
    clean_path, _, _ = split_reader_relpath(relpath)
    if not clean_path:
        return ""
    exact_path = os.path.join(root, clean_path.replace("/", os.sep))
    if os.path.exists(exact_path):
        return clean_path
    target = clean_path.lower()
    for dirpath, _, filenames in os.walk(root):
        for filename in filenames:
            rel = os.path.relpath(os.path.join(dirpath, filename), root).replace(os.sep, "/")
            if rel.lower() == target:
                return rel
    return ""

def find_chm_start_path(files_root, manifest):
    default_topic = resolve_existing_reader_path(files_root, manifest.get("default_topic", ""))
    if default_topic:
        return default_topic

    toc = manifest.get("toc", [])
    if toc:
        toc_path = resolve_existing_reader_path(files_root, toc[0].get("href", ""))
        if toc_path:
            return toc_path

    preferred = ("index.html", "index.htm", "default.html", "default.htm", "start.html", "start.htm")
    for candidate in preferred:
        resolved = resolve_existing_reader_path(files_root, candidate)
        if resolved:
            return resolved

    html_candidates = []
    for dirpath, _, filenames in os.walk(files_root):
        for filename in filenames:
            ext = os.path.splitext(filename)[1].lower()
            if ext in (".html", ".htm", ".xhtml"):
                rel = os.path.relpath(os.path.join(dirpath, filename), files_root).replace(os.sep, "/")
                html_candidates.append(rel)
    html_candidates.sort(key=lambda item: item.lower())
    return html_candidates[0] if html_candidates else ""

def ensure_chm_cache(path):
    paths = get_chm_cache_paths(path)
    manifest_path = paths["manifest_path"]
    if os.path.isfile(manifest_path):
        with open(manifest_path, "r", encoding="utf-8") as handle:
            return json.load(handle)

    os.makedirs(READER_CHM_CACHE_ROOT, exist_ok=True)
    tmp_root = f"{paths['root']}.tmp-{os.getpid()}-{int(time.time() * 1000)}"
    files_root = os.path.join(tmp_root, "files")
    os.makedirs(files_root, exist_ok=True)
    try:
        result = subprocess.run(
            ["7z", "x", "-y", f"-o{files_root}", path],
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            check=False,
            text=True,
        )
        if result.returncode != 0:
            raise RuntimeError(result.stdout.strip() or "7z extraction failed")

        manifest = {
            "cacheKey": paths["key"],
            "sourcePath": os.path.realpath(path),
            "title": "",
            "default_topic": "",
            "contents_file": "",
            "toc": [],
            "start_path": "",
        }
        hhp_files = []
        hhc_files = []
        for dirpath, _, filenames in os.walk(files_root):
            for filename in filenames:
                lower = filename.lower()
                rel = os.path.relpath(os.path.join(dirpath, filename), files_root).replace(os.sep, "/")
                if lower.endswith(".hhp"):
                    hhp_files.append(rel)
                elif lower.endswith(".hhc"):
                    hhc_files.append(rel)

        hhp_files.sort(key=lambda item: item.lower())
        hhc_files.sort(key=lambda item: item.lower())

        for rel in hhp_files:
            metadata = parse_chm_hhp(os.path.join(files_root, rel.replace("/", os.sep)))
            if metadata.get("title") and not manifest["title"]:
                manifest["title"] = metadata["title"]
            if metadata.get("default_topic") and not manifest["default_topic"]:
                manifest["default_topic"] = metadata["default_topic"]
            if metadata.get("contents_file") and not manifest["contents_file"]:
                manifest["contents_file"] = metadata["contents_file"]
            if manifest["default_topic"] and manifest["contents_file"]:
                break

        toc_candidates = []
        if manifest["contents_file"]:
            toc_candidates.append(manifest["contents_file"])
        toc_candidates.extend(hhc_files)
        seen = set()
        for rel in toc_candidates:
            resolved = resolve_existing_reader_path(files_root, rel)
            if not resolved or resolved in seen:
                continue
            seen.add(resolved)
            toc = parse_chm_toc(os.path.join(files_root, resolved.replace("/", os.sep)))
            if toc:
                manifest["toc"] = toc
                break

        manifest["start_path"] = find_chm_start_path(files_root, manifest)
        if not manifest["title"]:
            manifest["title"] = os.path.splitext(os.path.basename(path))[0]
        if not manifest["start_path"]:
            raise RuntimeError("No HTML entry point found in CHM archive")

        if os.path.isdir(paths["root"]):
            if os.path.isfile(manifest_path):
                with open(manifest_path, "r", encoding="utf-8") as handle:
                    return json.load(handle)
            remove_tree(paths["root"])
        os.replace(tmp_root, paths["root"])
        with open(manifest_path, "w", encoding="utf-8") as handle:
            json.dump(manifest, handle, ensure_ascii=False, indent=2)
        return manifest
    except Exception:
        try:
            remove_tree(tmp_root)
        except OSError:
            pass
        raise

def get_reader_chm_content_root(path):
    cache_paths = get_chm_cache_paths(path)
    manifest = ensure_chm_cache(path)
    return cache_paths["files_root"], manifest

def resolve_chm_content_file(root, manifest, relpath=""):
    requested = relpath or manifest.get("start_path", "")
    clean_path = resolve_existing_reader_path(root, requested) if requested else manifest.get("start_path", "")
    if not clean_path:
        return "", ""
    real_path = os.path.realpath(os.path.join(root, clean_path.replace("/", os.sep)))
    if not real_path.startswith(os.path.realpath(root) + os.sep) and real_path != os.path.realpath(root):
        return "", ""
    if os.path.isdir(real_path):
        for candidate in ("index.html", "index.htm", "default.html", "default.htm"):
            nested = resolve_existing_reader_path(root, f"{clean_path.rstrip('/')}/{candidate}")
            if nested:
                clean_path = nested
                real_path = os.path.realpath(os.path.join(root, clean_path.replace("/", os.sep)))
                break
    if not os.path.isfile(real_path):
        return "", ""
    return real_path, clean_path

def get_reader_format_from_name(name, mtype=""):
    ext = os.path.splitext(name or "")[1].lower().lstrip(".")
    if ext in READER_SUPPORTED_FORMATS:
        return ext
    mtype = (mtype or "").lower()
    mimetype_map = {
        "text/plain": "txt",
        "text/markdown": "md",
        "text/html": "html",
        "application/xhtml+xml": "xhtml",
        "application/xml": "xml",
        "application/pdf": "pdf",
        "application/epub+zip": "epub",
        "application/x-fictionbook+xml": "fb2",
        "application/fb2+xml": "fb2",
        "application/vnd.ms-htmlhelp": "chm",
        "application/x-chm": "chm",
        "application/vnd.amazon.ebook": "azw3",
        "application/x-mobipocket-ebook": "mobi",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document": "docx",
        "multipart/related": "mhtml",
        "application/x-cbz": "cbz",
        "application/x-cbr": "cbr",
        "application/x-cbt": "cbt",
        "application/x-cb7": "cb7",
    }
    return mimetype_map.get(mtype, "")

def get_doc_display_name(doc):
    name = ""
    try:
        name = getattr(doc, "filename", "") or ""
    except Exception:
        name = ""
    if not name:
        try:
            name = os.path.basename(normalize_file_path(getattr(doc, "url", "") or ""))
        except Exception:
            name = ""
    return name

def is_reader_supported_doc(doc):
    name = get_doc_display_name(doc)
    return get_reader_format_from_name(name, getattr(doc, "mtype", "")) in READER_SUPPORTED_FORMATS

def get_reader_payload_path(doc):
    url = normalize_file_path(getattr(doc, "url", "") or "")
    if url and os.path.exists(url):
        return url
    xt = rclextract.Extractor(doc)
    return normalize_file_path(xt.idoctofile(doc.ipath, doc.mimetype))

def is_allowed_reader_path(path, config):
    if not path:
        return False
    real_path = os.path.realpath(path)
    for d in config["dirs"]:
        try:
            root = os.path.realpath(d)
            if os.path.commonpath([real_path, root]) == root:
                return True
        except Exception:
            continue
    return False

def make_reader_token(path, mimetype="", name=""):
    return appdata.token_for_path(path, mimetype, name)

def read_reader_token(token):
    if token.startswith('share.'):
        return sharelinks.resource_payload(token)
    return appdata.token_payload(token)

def truncated_udi_prefix(udi):
    # A 128-byte Recoll prefix may end part way through a UTF-8 character.
    # The same bytes can surface as literal escapes or a replacement character.
    match = re.search(r'(?:\ufffd|(?:\\x[0-9a-f]{2}){1,3}).{22}\Z', udi)
    if match:
        prefix = udi[:match.start()]
        if 125 <= len(prefix.encode()) < 128:
            return prefix
    return None


def lookup_udi(db, config, udi, number):
    def fetch(key):
        return db.getDoc(key, number) if number else db.getDoc(key)

    doc = fetch(udi)
    if getattr(doc, 'url', ''):
        return doc

    # Recover the exact bytes from the Q term, including the entire digest.
    prefix = truncated_udi_prefix(udi)
    if prefix is None:
        return None
    import xapian
    path = config['extradbs'][number - 1] if number else get_dbdir(config['confdir'])
    index = xapian.Database(os.fsdecode(path))
    try:
        key = None
        for entry in index.allterms(b'Q' + prefix.encode()):
            candidate = entry.term[1:]
            if udi in (candidate.decode('utf-8', 'replace'), candidate.decode('utf-8', 'backslashreplace')):
                if key is not None:
                    return None
                key = candidate
        return fetch(key) if key is not None else None
    finally:
        index.close()


def resolve_doc_from_result_query(resnum, query=None):
    config = get_config()
    q = query or get_query(config)
    appdata.search_event(config, q)
    rclq, db, _ = recoll_initsearch(q, config)
    if q.get("rcludi") and not hasattr(db, 'getDoc'):
        # Older Recoll bindings only expose the UDI on query results. Never
        # substitute a different result at the old position after reindexing.
        udi = q['rcludi']
        prefix = truncated_udi_prefix(udi)
        key = prefix + '\ufffd' + udi[-22:] if prefix else udi
        hits = islice(rclq, config['maxresults'] or None)
        doc = next((hit for hit in hits if hit.rcludi in (udi, key)), None)
    elif q.get("rcludi"):
        # Recoll returns a truthy, empty Doc for a missing UDI. Try the
        # owning folder first so normal opens don't log misses in other DBs.
        numbers = range(len(config['extradbs']) + 1)
        folders = config['folder_indexes']
        for number, root in enumerate(folders, len(numbers) - len(folders)):
            if q['rcludi'].startswith(root + '/'):
                numbers = (number,)
                break
        for number in numbers:
            doc = lookup_udi(db, config, q['rcludi'], number)
            if getattr(doc, 'url', ''):
                break
        else:
            doc = None
    else:
        if resnum < 0 or resnum > rclq.rowcount - 1:
            bottle.abort(404, "Bad result index %d" % resnum)
        rclq.scroll(resnum)
        doc = rclq.fetchone()
    if not doc:
        bottle.abort(404, "Document not found")
    source = normalize_file_path(getattr(doc, 'url', '') or '')
    if not is_allowed_reader_path(source, config):
        bottle.abort(403, 'Document access denied')
    return config, q, rclq, db, doc

def get_reader_path_for_doc(doc, config):
    path = get_reader_payload_path(doc)
    if not is_allowed_reader_path(path, config):
        bottle.abort(403, "Reader access denied")
    return path

def build_reader_item(doc, config, path):
    name = get_doc_display_name(doc)
    reader_format = get_reader_format_from_name(name, getattr(doc, "mtype", ""))
    # Body resources and progress must refer to the same registered source.
    # Container members keep their own identity and cannot use a parent token.
    ref = appdata.register_doc(doc, config)
    if ref['ipath']:
        # Use Recoll's existing member extraction/preview, never the bytes of
        # the parent archive. This read-only source retains its member ID.
        preview_query = dict(bottle.request.query)
        preview_query['highlight'] = '0'
        if getattr(doc, 'rcludi', ''):
            preview_query['rcludi'] = doc.rcludi
        preview_index = max(0, select_int([bottle.request.query.get('resnum')], default=0))
        return appdata.reader_metadata({
            'name': name, 'title': getattr(doc, 'title', '') or name,
            'author': getattr(doc, 'author', '') or '', 'path': path,
            'format': 'html', 'sourceFormat': reader_format, 'readOnlyPreview': True,
            'url': account_web.app_url(f'/preview/{preview_index}?{urlencode(preview_query)}'),
            'supported': True,
        }, doc=doc, config=config)
    token = appdata.token_for_path(path, getattr(doc, "mtype", ""), name,
                                   document_id=ref['id'])
    item = {
        "name": name,
        "title": select([getattr(doc, "title", ""), name, "?"], [None, ""]),
        "author": getattr(doc, "author", "") or "",
        "path": path,
        "format": reader_format,
        "size": os.path.getsize(path),
        "mtime": int(getattr(doc, "mtime", 0) or 0),
        "token": token,
        "url": account_web.app_url(f"/api/reader/file/{urlquote(token)}"),
        "supported": reader_format in READER_SUPPORTED_FORMATS,
    }
    if reader_format == "txt":
        item["manifestUrl"] = account_web.app_url(f"/api/reader/txt/{urlquote(token)}/manifest")
    elif reader_format == "chm":
        item["manifestUrl"] = account_web.app_url(f"/api/reader/chm/{urlquote(token)}/manifest")
    elif reader_format == "epub":
        item["manifestUrl"] = account_web.app_url(f"/api/reader/epub/{urlquote(token)}/manifest")
    return appdata.reader_metadata(item, doc=doc, config=config)

def reader_directory_page(root, config, selected=None, *, recursive=True, share_token=None, scope=None):
    """Page around the open book, or continue from a previously returned book."""
    query = bottle.request.query
    paged = scope == 'siblings' or query.get('paged') == '1'
    limit = READER_DIRECTORY_PAGE_SIZE if paged else READER_FOLDER_SCAN_LIMIT
    before, after = query.get('before_id'), query.get('after_id')
    if (before and after) or (scope == 'next' and (before or after)):
        bottle.abort(400, '请选择一个翻页方向')
    cursor = None
    if paged and (before or after):
        if share_token:
            _, edge = sharelinks.shared_document(share_token, before or after)
        else:
            edge = appdata.document(before or after, config)
        cursor = edge['source_path']
        if (os.path.commonpath([root, cursor]) != root or
                (not recursive and os.path.dirname(cursor) != root)):
            bottle.abort(400, '分页位置不在当前目录内')

    allowed_files = None
    if not recursive and not is_allowed_reader_path(root, config):
        roots = {os.path.realpath(path) for path in config['dirs']}
        allowed_files = [os.path.basename(path) for path in roots
                         if os.path.dirname(path) == root and os.path.isfile(path)]

    def candidates(anchor=None, reverse=False):
        paths = reader_paths(root, recursive=recursive, anchor=anchor, reverse=reverse,
                             allowed_files=allowed_files)
        if recursive:
            paths = (path for path in paths if get_reader_format_from_name(path))
        else:
            paths = account_store.reader_candidates(appdata.scope(config), paths)
        for path in paths:
            if os.access(path, os.R_OK):
                yield path

    if scope == 'next':
        # Native continuation needs just the current book and its successor,
        # even when the selection is beyond the unpaged directory limit.
        paths = [selected, *islice(candidates(selected), 1)]
        limit = 2
        has_previous = has_next = False
    elif cursor:
        stream = candidates(cursor, reverse=bool(before))
        paths = list(islice(stream, limit))
        more = next(stream, None) is not None
        if before:
            paths.reverse()
        has_previous, has_next = (more, True) if before else (True, more)
    elif selected and paged:
        # Start at the selection even when it is thousands of files into a folder.
        previous, following = candidates(selected, True), candidates(selected)
        left = list(islice(previous, limit // 2))
        right = list(islice(following, limit - 1 - len(left)))
        left.extend(islice(previous, limit - 1 - len(left) - len(right)))
        paths = left[::-1] + [selected] + right
        has_previous = next(previous, None) is not None
        has_next = next(following, None) is not None
    else:
        stream = candidates()
        paths = list(islice(stream, limit))
        has_previous, has_next = False, next(stream, None) is not None
        if selected and selected not in paths:
            paths.insert(0, selected)
            if len(paths) > limit:
                paths.pop()
                has_next = True

    refs = appdata.reader_directory_documents(paths, config)
    index = next((i for i, ref in enumerate(refs) if ref['source_path'] == selected), 0)
    return refs, dict(currentIndex=index, count=len(refs), pageSize=limit, truncated=not paged and has_next,
                      hasPrevious=has_previous, hasNext=has_next and paged)


def build_reader_folder_item(ref, root_dir, config, folder_key=None, shelf_document_id=None):
    path, reader_format = ref['source_path'], ref['format']
    stat = os.stat(path)
    token = appdata.reader_token(ref)
    quoted_token = urlquote(token)
    item = {
        "name": os.path.basename(path),
        "title": ref['title'],
        "author": "",
        "path": path,
        "root": root_dir,
        "format": reader_format,
        "size": stat.st_size,
        "mtime": int(stat.st_mtime),
        "token": token,
        "url": account_web.app_url(f"/api/reader/file/{quoted_token}"),
        "supported": True,
    }
    if reader_format in ("txt", "chm", "epub"):
        item["manifestUrl"] = account_web.app_url(f"/api/reader/{reader_format}/{quoted_token}/manifest")
    return appdata.reader_metadata(item, config=config, folder_key=folder_key,
                                   shelf_document_id=shelf_document_id, ref=ref)


def scan_txt_directory(book, config):
    root = os.path.dirname(book['path'])
    refs, page = reader_directory_page(root, config, book['path'], recursive=False)
    page['items'] = [dict(book, root=root) if ref['id'] == book['documentId'] else
                     build_reader_folder_item(ref, root, config) for ref in refs]
    return page


def scan_reader_folder(current_doc, config, root_dir=None):
    current_path = get_reader_path_for_doc(current_doc, config) if current_doc is not None else None
    root_dir = os.path.realpath(root_dir or os.path.dirname(current_path))
    shelf = appdata.folder_shelf_metadata(root_dir, config)
    folder_key = appdata.folder_key(root_dir, config)
    resume_warning = ''
    query = bottle.request.query
    if query.get('resume') != '0' and not (query.get('before_id') or query.get('after_id')):
        resume = account_store.get_folder_resume(account_web.current_user()['id'], folder_key)
        if resume:
            try:
                resumed = appdata.document(resume['last_document_id'], config)
                if os.path.commonpath([resumed['source_path'], root_dir]) == root_dir:
                    current_path = resumed['source_path']
                else:
                    resume_warning = '上次阅读的文件已不在该目录中，已打开其他可用文件。'
            except (NotFound, ValidationError, OSError):
                resume_warning = '上次阅读的文件已不可用，已打开其他可用文件。'
    scope = query.get('scope') if current_doc is not None and query.get('resume') == '0' else None
    if scope not in ('siblings', 'next'):
        scope = None
    refs, page = reader_directory_page(root_dir, config, current_path, recursive=not scope, scope=scope)
    if scope:
        page['scope'] = scope
    if not refs and not (query.get('before_id') or query.get('after_id')):
        bottle.abort(404, '该文件夹中没有可阅读的文件')
    items = [build_reader_folder_item(ref, root_dir, config, folder_key, shelf['documentId'])
             for ref in refs]
    return dict(page, mode='folder', root=root_dir, folderKey=folder_key, shelf=shelf,
                resumeWarning=resume_warning, items=items)


def get_dbdir(confdir):
    # recoll API expects bytes, not strings
    return os.fsencode(effective_dbdir(rclconfig.RclConfig(os.path.expanduser(confdir))))

#}}}
def commonpathprefix(paths):
    if len(paths) == 0:
        return ""
    common = [p for p in paths[0].split("/") if len(p)]
    for path in paths[1:]:
        # Keep only the paths elements at the start which are common with the currently
        # calculated common part
        np = [p for p in path.split("/") if len(p)]
        nc = []
        for i in range(len(np)):
            if i >= len(common) or np[i] != common[i]:
                break
            nc.append(np[i])
        if len(nc) == 0:
            return ""
        common = nc
    return "/" + "/".join(common) + "/"

#{{{ get_config
def get_config():
    if 'recoll.config' in bottle.request.environ:
        return bottle.request.environ['recoll.config']
    config = {}
    envdir = bottle.request.environ.get('RECOLL_CONFDIR') or safe_envget('RECOLL_CONFDIR')
    # get useful things from recoll.conf
    rclconf = rclconfig.RclConfig(envdir)
    config['confdir'] = rclconf.getConfDir()
    topdirs = [os.path.expanduser(d) for d in shlex.split(explicit_config_param(rclconf, 'topdirs') or '')]
    config['dirs'] = dict.fromkeys(topdirs, config['confdir'])
    config['commonprefix'] = commonpathprefix(topdirs)
    # add topdirs from extra config dirs
    extraconfdirs = bottle.request.environ.get('RECOLL_EXTRACONFDIRS') or safe_envget('RECOLL_EXTRACONFDIRS')
    config['extraconfdirs'] = shlex.split(extraconfdirs or '')
    main_db = effective_dbdir(rclconf).resolve()
    databases = {main_db: None}
    for directory in config['extraconfdirs']:
        extra = rclconfig.RclConfig(directory)
        roots = explicit_config_param(extra, 'topdirs') or ''
        config['dirs'].update(dict.fromkeys(map(os.path.expanduser, shlex.split(roots)), directory))
        databases[effective_dbdir(extra).resolve()] = None

    # A folder index covers part of the same library. Keeping its physical
    # layout out of dirs/extraconfdirs preserves existing document identities.
    config['folder_indexes'] = {}
    folders = (bottle.request.environ.get('RECOLL_WEBUI_FOLDER_CONFDIRS')
               or safe_envget('RECOLL_WEBUI_FOLDER_CONFDIRS'))
    if folders:
        parents = {Path(root).resolve() for root in topdirs}
        excluded = {Path(path).resolve() for path in shlex.split(rclconf.getConfParam('skippedPaths') or '')}
        for directory in shlex.split(folders):
            extra = rclconfig.RclConfig(directory)
            roots = configured_topdirs(extra)
            dbdir = effective_dbdir(extra).resolve()
            if len(roots) != 1 or roots[0].resolve().parent not in parents or roots[0].resolve() not in excluded:
                raise ValueError('子索引必须对应主文库 skippedPaths 排除的一级目录。')
            name = str(roots[0].resolve())
            if name in config['folder_indexes'] or dbdir in databases:
                raise ValueError('子索引的文库目录和数据库必须唯一。')
            config['folder_indexes'][name] = directory
            databases[dbdir] = None
    config['extradbs'] = [os.fsencode(path) for path in databases if path != main_db]
    config['stemlang'] = rclconf.getConfParam('indexstemminglanguages')

    # Possibly adjust user config defaults with data from recoll.conf. Some defaults which are
    # generally suitable like dirdepth=2 can be unworkable on big data sets (causing init errors so
    # that they can't even be adjusted from the UI). The 2nd parameter asks for an int conversion
    fetches = [("context", 1), ("stem", 1),("timefmt", 0),("dirdepth", 1),("maxchars", 1),
               ("maxresults", 1), ("perpage", 1), ("csvfields", 0), ("title_link", 0),
               ("collapsedups", 1), ("synonyms", 0), ("noresultlinks", 1), ("logquery", 1),
               ("shortenpaths", 1), ("permlinks", 1), ("res_permlink", 1), ("queryfrag", 0),
               ("search_timeout", 1),
               ]
    defaults = dict(DEFAULTS)
    for k, isint in fetches:
        value = rclconf.getConfParam("webui_" + k)
        if value is not None:
            defaults[k] = int(value) if isint else value
    config.update(defaults)
    if config['search_timeout'] <= 0:
        raise ValueError('webui_search_timeout must be positive')
    config['rclc_nosettings'] = int(rclconf.getConfParam('webui_nosettings') or 0)
    config['locked_search_options'] = (
        {k: defaults[k] for k in ('stem', 'collapsedups')}
        if config['rclc_nosettings'] else {})
    # Only validated account preferences can override administrator defaults.
    preferences = account_web.current_settings().get('preferences', {})
    editable = {'stem', 'collapsedups', 'maxresults', 'perpage', 'context', 'maxchars',
                'timefmt', 'dirdepth', 'title_link', 'csvfields', 'shortenpaths'}
    if not config['rclc_nosettings']:
        # Compact Web defaults can hide every subfolder or leave too little
        # text to expand. Apply native defaults before explicit user choices.
        if bottle.request.path == '/api/search':
            config['maxchars'] = max(1200, config['maxchars'])
            config['context'] = max(96, config['context'])
        elif bottle.request.path == '/api/search/options':
            config['dirdepth'] = max(1, config['dirdepth'])
        config.update({k: v for k, v in preferences.items() if k in editable})
    # Fix csvfields: get rid of invalid ones to avoid needing tests in the dump function
    cf = config['csvfields'].split()
    ncf = [f for f in cf if f in FIELDS]
    config['csvfields'] = ' '.join(ncf)
    config['fields'] = ' '.join(FIELDS)
    # get mountpoints
    config['mounts'] = {}
    for d in config['dirs']:
        user = account_web.current_user()
        name = 'mount_%s_%s' % (user['id'], urlquote(d,'')) if user else ''
        cookie_value = bottle.request.get_cookie(name) if user else None
        mount_value = account_web.read_payload(cookie_value, 'device-mount') if cookie_value else None
        config['mounts'][d] = select([mount_value.get('url') if mount_value else None,
                                      rclconf.getConfParam(f"webui_mount_{d}"),
                                      f"file://{d}"],
                                     [None, ''])

    # Parameters set by the admin in the recoll configuration
    # file. These override anything else, so read them last
    val = rclconf.getConfParam('webui_nojsoncsv')
    val = 0 if val is None else int(val)
    config['rclc_nojsoncsv'] = val

    val = rclconf.getConfParam('webui_maxperpage')
    val = 0 if val is None else int(val)
    config['rclc_maxperpage'] = val
    if val:
        if config['perpage'] == 0 or config['perpage'] > val:
            config['perpage'] = val

    val = preferences.get('defaultsort') if not config['rclc_nosettings'] else None
    val = val or str(rclconf.getConfParam('webui_defaultsort'))
    config['defsortidx'] = 0
    for i in range(len(SORTS)):
        if SORTS[i][0] == val or SORTS[i][1] == val:
            config['defsortidx'] = i
            break
    bottle.request.environ['recoll.config'] = config
    return config
#}}}
#{{{ get_dirs
def get_dirs(tops, depth, selected=None):
    # A previous search may refer to a directory below today's depth setting.
    choices = {selected} if selected and selected != '<all>' else set()
    for top in tops:
        # We do the conversion to bytes here, because Python versions
        # before 3.7 won't do the right thing if the locale is C,
        # which would be the case with a default apache install
        top = top.encode('utf-8', 'surrogateescape')
        dirs = [top]
        for d in range(1, depth+1):
            dirs = dirs + glob.glob(top + b'/*' * d)
        prefix = os.path.dirname(top.rstrip(b'/')).rstrip(b'/') + b'/'
        for path in dirs:
            if not os.path.isdir(path):
                continue
            try:
                name = path.removeprefix(prefix).decode('utf-8')
            except UnicodeDecodeError:
                # The Web form and the native API both send UTF-8 search terms.
                continue
            if name and name != '<all>':
                choices.add(name)
    return sorted(choices, key=lambda name: (name.lower(), name))
#}}}
#{{{ get_query
def get_query(config=None, params=None):
    defsortidx = config['defsortidx'] if config and 'defsortidx' in config else 0
    params = bottle.request.query if params is None else params
    if hasattr(params, 'decode'):
        try:
            params = params.decode('utf-8')
        except UnicodeError:
            bottle.abort(400, '检索条件必须使用 UTF-8 编码')
    query = {
        'query': select([params.get('query'), '']),
        'before': select([params.get('before'), '']),
        'after': select([params.get('after'), '']),
        'dir': params.get('dir') or '<all>',
        'sort': select([params.get('sort'), SORTS[defsortidx][0]], [None, '']),
        'ascending': select_int([params.get('ascending'), 0], default=0),
        # Reader runtimes may write non-numeric positions like "121:06" into the
        # browser URL. Treat invalid search page values as "first page" instead
        # of failing the whole request.
        'page': select_int([params.get('page'), 0], default=0, minimum=0),
        'highlight': select_int([params.get('highlight'), 1], default=1),
        'snippets': select_int([params.get('snippets'), 1], default=1),
    }
    if params.get('rcludi'):
        query['rcludi'] = params.get('rcludi')
    if params.get('search_id'):
        query['search_id'] = params.get('search_id')
    #msg("query['query'] : %s" % query['query'])
    return query
#}}}
#{{{ query_to_recoll_string
def query_to_recoll_string(q):
    qs = q['query']
    if len(q['after']) > 0 or len(q['before']) > 0:
        qs += " date:%s/%s" % (q['after'], q['before'])
    qdir = q['dir']
    if qdir != '<all>':
        qs += " dir:\"%s\" " % qdir
    return qs
#}}}
#{{{ recoll_initsearch
def recoll_initsearch(q, config=None):
    config = get_config() if config is None else config
    try:
        appdata.validate_query(q)
    except ValidationError as exc:
        bottle.abort(400, str(exc))
    confdir = config['confdir']
    # Keep the database order stable for getDoc. Recoll applies the dir
    # constraint in query_to_recoll_string across the whole set.
    if q['dir'] != '<all>' and q['dir'].split('/', 1)[0] not in {Path(d).name for d in config['dirs']}:
        bottle.abort(400, 'no matching database for search directory ' + q['dir'])

    if index_absent(Path(os.fsdecode(get_dbdir(confdir))).resolve()):
        bottle.abort(503, 'Recoll 索引尚未建立，搜索暂不可用。')
    db = recoll.connect(confdir, extra_dbs=config['extradbs'])

    # Compare to "None" because of the conv. to str done while setting from cookies
    if config["synonyms"] and config["synonyms"] != "None":
        try:
            db.setSynonymsFile(config["synonyms"])
        except:
            # Only supported from recoll 1.40.3, just ignore the error for now
            msg(f"Setting synonyms to [{config['synonyms']}] failed")
            pass

    db.setAbstractParams(config['maxchars'], config['context'])
    query = db.query()
    query.sortby(q['sort'], q['ascending'])
    qs = ""
    try:
        qs = query_to_recoll_string(q)
        if "queryfrag" in config and config["queryfrag"]:
            qs += " " + config["queryfrag"]
        if "logquery" in config and config["logquery"]:
            msg(f"Query: {qs}")
        query.execute(qs, config['stem'], config['stemlang'],
                      collapseduplicates=config['collapsedups'])
    except Exception as ex:
        # Do not turn execution errors into successful zero-result history.
        bottle.abort(400, '查询执行失败，请检查检索表达式')
    return query, db, qs
#}}}
#{{{ HlMeths
class HlMeths:
    def __init__(self, highlight=True):
        self.highlight = highlight

    def startMatch(self, idx):
        return '<span class="search-result-highlight">' if self.highlight else ''

    def endMatch(self):
        return '</span>' if self.highlight else ''


def reader_match_terms(snippet, expression):
    """Carry literal matched words into the reader, never a Recoll expression.

    A highlighted excerpt includes stemming-expanded words as they occur in the
    document. When snippets are disabled, use positive literal query terms and
    leave metadata-only searches without a misleading content-hit action.
    """
    class Matches(HTMLParser):
        def __init__(self):
            super().__init__(convert_charrefs=True)
            self.depth = 0
            self.parts = []
            self.terms = []

        def handle_starttag(self, tag, attrs):
            if self.depth:
                self.depth += 1
            elif 'search-result-highlight' in dict(attrs).get('class', '').split():
                self.depth = 1
                self.parts = []

        def handle_endtag(self, tag):
            if self.depth:
                self.depth -= 1
                if not self.depth:
                    self.terms.append(''.join(self.parts))

        def handle_data(self, data):
            if self.depth:
                self.parts.append(data)

    parser = Matches()
    parser.feed(snippet or '')
    terms = parser.terms
    if not terms:
        try:
            tokens = shlex.split(expression or '')
        except ValueError:
            tokens = []
        negate = False
        for token in tokens:
            token = token.strip('()')
            if token.upper() in ('AND', 'OR'):
                continue
            if token.upper() == 'NOT':
                negate = True
                continue
            if negate or token.startswith('-'):
                negate = False
                continue
            if ':' in token or '*' in token or '?' in token:
                continue
            terms.append(token)
    return list(dict.fromkeys(term.strip()[:200] for term in terms if term.strip()))[:16]
#}}}
#{{{ snippet cache
_g_snippet_cache = collections.OrderedDict()
_g_snippet_cache_lock = threading.Lock()

def get_cached_snippet(key):
    with _g_snippet_cache_lock:
        snippet = _g_snippet_cache.pop(key, None)
        if snippet is not None:
            _g_snippet_cache[key] = snippet
        return snippet

def put_cached_snippet(key, snippet):
    with _g_snippet_cache_lock:
        _g_snippet_cache[key] = snippet
        while len(_g_snippet_cache) > SNIPPET_CACHE_SIZE:
            _g_snippet_cache.popitem(last=False)
#}}}
#{{{ recoll_search
def recoll_search(q):
    config = get_config()
    # Recoll's native calls hold the GIL. Run them outside the web process so a
    # slow wildcard expansion cannot block unrelated requests, and can be stopped.
    qs = query_to_recoll_string(q)
    if config.get('queryfrag'):
        qs += ' ' + config['queryfrag']
    with _g_snippet_cache_lock:
        cached = [(key, value) for key, value in _g_snippet_cache.items() if key[0] == qs]
    try:
        completed = subprocess.run(
            [sys.executable, os.path.join(APP_ROOT, 'search_worker.py')],
            input=pickle.dumps((q, config, bottle.request.path, cached)),
            stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=True,
            timeout=config['search_timeout'])
    except subprocess.TimeoutExpired:
        bottle.abort(504, '搜索超时（超过 %s 秒），请缩小关键词范围或减少通配符后重试。' % config['search_timeout'])
    except subprocess.CalledProcessError as exc:
        msg(exc.stderr.decode('utf-8', 'replace'))
        raise
    if completed.stderr:
        msg(completed.stderr.decode('utf-8', 'replace'))
    response = pickle.loads(completed.stdout)
    if 'error' in response:
        bottle.abort(response['status'], response['error'])
    q.update(response['query'])
    config.update(response['config'])
    for key, snippet in response['snippets']:
        put_cached_snippet(key, snippet)
    return response['result']


def run_recoll_search(q, config, path):
    tstart = datetime.datetime.now()
    results = []
    query, _, qs = recoll_initsearch(q, config)
    nres = query.rowcount
    if "rcludi" in q and q["rcludi"]:
        rcludi = q["rcludi"]
        nres = 1
        q['page'] = 1
    else:
        rcludi = None
    if config['maxresults'] == 0:
        config['maxresults'] = nres
    if nres > config['maxresults']:
        nres = config['maxresults']
    if config['perpage'] == 0 or q['page'] == 0:
        config['perpage'] = nres
        q['page'] = 1
    # "Show all" is still bounded by the administrator's HTML page limit.
    # Explicit JSON/CSV exports retain their existing full-result semantics.
    if path not in ('/json', '/csv') and config['rclc_maxperpage']:
        config['perpage'] = min(config['perpage'], config['rclc_maxperpage'])
    offset = (q['page'] - 1) * config['perpage']

    if query.rowcount > 0 and offset < nres:
        if type(query.next) == int:
            query.next = offset
        else:
            query.scroll(offset, mode='absolute')

    highlight = bool(q.get('highlight'))
    # Some Recoll versions insert their own match tags when methods is omitted.
    highlighter = HlMeths(highlight)

    udibreak = False
    while len(results) < min(config['perpage'], max(0, nres - offset)):
        try:
            doc = query.fetchone()
            # Later Recoll versions return None at EOL instead of
            # exception This change restores conformance to PEP 249
            # Python Database API Specification
            if not doc:
                break
            if rcludi:
                if doc['rcludi'] == rcludi:
                    udibreak = True
                else:
                    continue
        except:
            break
        d = {}
        for f in FIELDS:
            v = getattr(doc, f)
            if v is not None:
                d[f] = v
            else:
                d[f] = ''
        d['source_url'] = d['url']
        if doc['mtype'] == "application/pdf" and doc['url'].startswith("file://"):
            try:
                # Note: getfirstmatchpage is only available from recoll 1.44
                pagenum, term = query.getfirstmatchpage(doc)
                d['url'] += f"#page={pagenum}&search={urlquote(term)}"
                if int(pagenum) > 0:
                    d['reader_match_page'] = int(pagenum)
                d['reader_match_term'] = str(term or '')[:200]
            except:
                pass
        d['label'] = select([d['title'], d['filename'], '?'], [None, ''])
        d['sha'] = hashlib.sha1((d['url']+d['ipath']).encode('utf-8')).hexdigest()
        d['time'] = timestr(d['mtime'], config['timefmt'])
        d['rcludi'] = doc['rcludi']
        if 'snippets' in q and q['snippets']:
            snippet_key = (qs, config['stem'], config['stemlang'], config['maxchars'],
                           config['context'], highlight, d['url'], d['ipath'],
                           d['mtime'])
            snippet = get_cached_snippet(snippet_key)
            if snippet is None:
                snippet = query.makedocabstract(doc, methods=highlighter)
                if not snippet:
                    try:
                        snippet = html_escape(doc['abstract'] or '')
                    except:
                        snippet = ''
                if snippet:
                    put_cached_snippet(snippet_key, snippet)
            d['snippet'] = snippet or ''
        d['reader_match_terms'] = reader_match_terms(d.get('snippet', ''), q.get('query', ''))
        if not d.get('reader_match_term'):
            d['reader_match_term'] = next(iter(d['reader_match_terms']), '')
        #for n,v in d.items():
        #    print("type(%s) is %s" % (n,type(v)))
        results.append(d)
        if udibreak:
            break
    tend = datetime.datetime.now()
    return results, nres, tend - tstart
#}}}
#}}}
#{{{ routes
#{{{ static
@bottle.route('/static/:path#.+#')
def server_static(path):
    return bottle.static_file(path, root=os.path.join(APP_ROOT, 'static'))
#}}}
@bottle.route('/staticdoc/:path#.+#')
def server_staticdoc(path):
    # Legacy URLs never expose an entire process-wide temporary directory.
    payload = read_reader_token(path)
    if not payload:
        bottle.abort(404, 'Document resource not found')
    return bottle.static_file(os.path.basename(payload['path']),
                              root=os.path.dirname(payload['path']), etag=False,
                              headers={'Cache-Control': 'private, no-store'})
#}}}
#{{{ file browser
def file_browser_path(value, config, roots=None, allow_non_utf8=False):
    if (not value or len(value) > 4096 or '\x00' in value or
            not os.path.isabs(value) or '..' in value.split(os.sep)):
        bottle.abort(400, '无效文件路径')
    path = os.path.realpath(value)
    if not allow_non_utf8:
        try:
            path.encode('utf-8')
        except UnicodeEncodeError:
            bottle.abort(400, '路径名称不是有效 UTF-8，暂时无法打开')
    roots = roots if roots is not None else [os.path.realpath(root) for root in config['dirs']]
    for root in roots:
        if os.path.commonpath([path, root]) == root:
            relative = os.path.relpath(path, root)
            if relative == '.' or not any(part.startswith('.') for part in relative.split(os.sep)):
                if is_allowed_reader_path(path, config):
                    return path
    bottle.abort(403, '此路径不在可浏览的文库范围内')


def file_browser_url(path=''):
    return account_web.app_url('/files') + ('?' + urlencode({'path': path}) if path else '')


def file_browser_item(name, path, kind):
    format_ = get_reader_format_from_name(path) if kind == 'file' else ''
    item = dict(name=name, path=path, kind=kind, format=format_, supported=False, url=None)
    try:
        name.encode('utf-8')
        path.encode('utf-8')
    except UnicodeEncodeError:
        # Linux preserves undecodable filename bytes with surrogateescape.
        # Show their escaped bytes without guessing an encoding or making a URL.
        item.update(name=os.fsencode(name).decode('ascii', 'backslashreplace'), path=None,
                    unavailable_reason='名称或目标路径不是有效 UTF-8，无法打开')
        return item
    if kind == 'directory':
        item['url'] = file_browser_url(path)
    else:
        item['supported'] = format_ in READER_SUPPORTED_FORMATS
        if item['supported']:
            query = '?' + urlencode({'path': path})
            item['url'] = account_web.app_url('/files/open') + query
            item['download_url'] = account_web.app_url('/download/file') + query
    return item


def file_browser_listing():
    config = get_config()
    value = bottle.request.query.getunicode('path', '')
    cursor = bottle.request.query.get('cursor', '')
    roots = list(dict.fromkeys(os.path.realpath(root) for root in config['dirs']))
    crumbs = [dict(name='文库根目录', path='', url=file_browser_url())]
    if not value:
        if cursor:
            bottle.abort(400, '请先选择文库目录')
        return dict(path='', title='文库根目录', breadcrumbs=crumbs, parent=None,
                    items=[file_browser_item(os.path.basename(root) or root, root, 'directory') for root in roots],
                    next_cursor=None, scanned=0, page_size=file_pager.page_size)
    path = file_browser_path(value, config, roots)
    if not os.path.isdir(path):
        bottle.abort(404, '文件夹已不存在或不可用')
    root = max((root for root in roots if os.path.commonpath([path, root]) == root), key=len)
    current = root
    crumbs.append(dict(name=os.path.basename(root) or root, path=root, url=file_browser_url(root)))
    relative = os.path.relpath(path, root)
    if relative != '.':
        for part in relative.split(os.sep):
            current = os.path.join(current, part)
            crumbs.append(dict(name=part, path=current, url=file_browser_url(current)))
    owner = (account_web.current_user()['id'], account_web.current_session()['id'])
    entries, next_cursor = file_pager.read(path, owner, appdata.scope(config), cursor)
    items = []
    for entry in entries:
        if entry.name.startswith('.'):
            continue
        try:
            safe_path = file_browser_path(entry.path, config, roots, allow_non_utf8=True) if entry.is_symlink() else entry.path
            if entry.is_dir():
                kind = 'directory'
            elif entry.is_file():
                kind = 'file'
            else:
                continue
        except bottle.HTTPError as error:
            if error.status_code == 403:
                continue
            raise
        except FileNotFoundError:
            continue
        items.append(file_browser_item(entry.name, safe_path, kind))
    return dict(path=path, title=os.path.basename(path) or path, breadcrumbs=crumbs,
                parent=file_browser_url(os.path.dirname(path) if path != root else ''),
                items=items, next_cursor=next_cursor, scanned=len(entries), page_size=file_pager.page_size)


@bottle.route('/files')
@bottle.view('files')
def file_browser():
    return dict(initial_path=bottle.request.query.getunicode('path', ''))


@bottle.route('/api/files')
def file_browser_api():
    bottle.response.content_type = 'application/json; charset=utf-8'
    try:
        data = file_browser_listing()
    except CursorExpired as error:
        bottle.response.status = 409
        data = dict(message=str(error))
    except bottle.HTTPError as error:
        bottle.response.status = error.status_code
        data = dict(message=str(error.body))
    except PermissionError:
        bottle.response.status = 403
        data = dict(message='没有读取此文件夹的权限。')
    except (FileNotFoundError, NotADirectoryError):
        bottle.response.status = 404
        data = dict(message='文件夹已不存在或不可用。')
    except OSError:
        bottle.response.status = 503
        data = dict(message='目录暂时无法读取，请稍后重试。')
    return json.dumps(data, ensure_ascii=False)


def file_browser_source(config):
    if len(bottle.request.query.getall('path')) != 1:
        bottle.abort(400, '请选择单个文件')
    path = file_browser_path(bottle.request.query.getunicode('path', ''), config)
    if not os.path.isfile(path):
        bottle.abort(404, '文件已不存在或不可用')
    if not os.access(path, os.R_OK):
        bottle.abort(403, '没有读取此文件的权限')
    format_ = get_reader_format_from_name(path)
    if format_ not in READER_SUPPORTED_FORMATS:
        bottle.abort(400, '此文件暂不支持在线阅读')
    return path, format_


@bottle.route('/files/open')
def file_browser_open():
    config = get_config()
    path, format_ = file_browser_source(config)
    try:
        document = appdata.register_path(path, format=format_, config=config)
    except (NotFound, ValidationError) as error:
        bottle.abort(404, str(error))
    bottle.redirect(account_web.app_url('/reader') + '?' + urlencode({
        'document_id': document['id'], 'return_to': file_browser_url(os.path.dirname(path)),
    }), 303)


LEADERBOARD_DIRS = json.loads(os.getenv('NOVELS_LEADERBOARD_DIRS', '{}'))
if not isinstance(LEADERBOARD_DIRS, dict) or any(
        not os.path.isabs(path) or mode not in ('files', 'folder') for path, mode in LEADERBOARD_DIRS.items()):
    raise ValueError('NOVELS_LEADERBOARD_DIRS requires absolute paths mapped to files or folder')
LEADERBOARD_DIRS = {os.path.realpath(path): mode for path, mode in LEADERBOARD_DIRS.items()}


def ranks_as_folder(folder):
    if folder in LEADERBOARD_DIRS:
        return LEADERBOARD_DIRS[folder] == 'folder'
    # Include unread siblings, ignoring subtrees containing only resources.
    count = 0
    try:
        with os.scandir(folder) as entries:
            for entry in entries:
                if entry.name.startswith('.'):
                    continue
                if entry.is_dir(follow_symlinks=False):
                    if any(get_reader_format_from_name(path) in READER_SUPPORTED_FORMATS
                           for path in reader_paths(entry.path, recursive=True)):
                        return False
                elif (entry.is_file(follow_symlinks=False)
                      and get_reader_format_from_name(entry.name) in READER_SUPPORTED_FORMATS):
                    count += 1
    except (PermissionError, FileNotFoundError):
        return False
    return count > 1


LEADERBOARD_METRICS = {'reads': '点击榜', 'favorites': '收藏榜'}
LEADERBOARD_PERIODS = {'all': ('总榜', None), 'day': ('一日榜', 1), 'week': ('七日榜', 7)}
LEADERBOARD_LIMIT = 30


def leaderboard_url(period, metric='reads'):
    query = {'period': period}
    if metric != 'reads':
        query['metric'] = metric
    return account_web.app_url('/leaderboard') + '?' + urlencode(query)


def library_location(path, roots):
    root = max((root for root in roots if os.path.commonpath([path, root]) == root),
               key=len, default=None)
    if root is None:
        return ''
    base = os.path.basename(root) or root
    relative = os.path.relpath(path, root)
    return base if relative == '.' else os.path.join(base, relative)


def leaderboard_rows(config, period, limit, metric='reads'):
    roots = tuple(dict.fromkeys(os.path.realpath(root) for root in config['dirs']))
    return_to = leaderboard_url(period, metric)
    folders, rows = {}, []

    def current_path(path):
        try:
            return file_browser_path(path, config, roots) == path
        except bottle.HTTPError:
            return False

    def folder_row(folder, count, book):
        return dict(name=os.path.basename(folder), location=library_location(folder, roots), count=count,
                    url=file_browser_url(folder), path=folder, grouped=True, document_id=book['id'],
                    format=book['format'])

    counts = account_store.bookshelf_add_counts if metric == 'favorites' else account_store.reading_open_counts
    for document in counts(appdata.scope(config), LEADERBOARD_PERIODS[period][1]):
        path = document['source_path']
        if document['format'] == 'folder':
            # An explicit folder bookmark belongs to that folder, never to its parent or every chapter.
            if path not in roots and current_path(path) and os.path.isdir(path) and os.access(path, os.R_OK | os.X_OK):
                folders.setdefault(path, []).append(document)
        elif (document['format'] in READER_SUPPORTED_FORMATS and current_path(path)
              and os.path.isfile(path) and os.access(path, os.R_OK)):
            folders.setdefault(os.path.dirname(path), []).append(document)

    for folder, books in folders.items():
        total = sum(book[metric] for book in books)
        if total < 2:
            continue
        if (folder not in roots and current_path(folder) and os.access(folder, os.R_OK | os.X_OK)
                and ranks_as_folder(folder)):
            # Today requires a document even when the leaderboard links to a directory.
            book = min(books, key=lambda doc: (-doc[metric], doc['source_path']))
            rows.append(folder_row(folder, total, book))
            continue
        for book in books:
            if book[metric] < 2:
                continue
            path = book['source_path']
            if book['format'] == 'folder':
                rows.append(folder_row(path, book[metric], book))
                continue
            url = account_web.app_url('/reader') + '?' + urlencode({
                'document_id': book['id'], 'return_to': return_to,
            })
            rows.append(dict(name=os.path.basename(path), location=library_location(folder, roots), count=book[metric],
                             url=url, path=path, document_id=book['id'], format=book['format']))

    rows.sort(key=lambda row: (-row['count'], row['name'].casefold(), row['path']))
    return rows[:limit]


@bottle.route('/leaderboard')
@bottle.view('leaderboard')
def leaderboard():
    metric = bottle.request.query.get('metric', 'reads')
    period = bottle.request.query.get('period', 'all')
    if metric not in LEADERBOARD_METRICS or period not in LEADERBOARD_PERIODS:
        bottle.abort(400, '无效的排行榜筛选条件')
    return dict(rows=leaderboard_rows(get_config(), period, LEADERBOARD_LIMIT, metric), metric=metric,
                metrics=[(label, leaderboard_url(period, key), key == metric)
                         for key, label in LEADERBOARD_METRICS.items()],
                periods=[(label, leaderboard_url(key, metric), key == period)
                         for key, (label, _) in LEADERBOARD_PERIODS.items()])


def lookup_url(**parameters):
    path = account_web.app_url('/character-lookup')
    query = urlencode({key: value for key, value in parameters.items() if value})
    return path + ('?' + query if query else '')


def lookup_config():
    config = get_config()
    return config | {'lookup_dbdir': os.fsdecode(get_dbdir(config['confdir'])),
                     'dirs': config['dirs'] | config['folder_indexes']}


@bottle.route('/character-lookup')
def character_lookup_page():
    config = lookup_config()
    scope = appdata.scope_version(config)
    lookup_store.seed(scope)
    lookup_store.kick(scope, config)
    owner = account_web.current_user()['id']
    query = bottle.request.query
    search = query.getunicode('q', '')[:120]
    page = min(select_int([query.page], default=1, minimum=1), 1000000)
    try:
        data = lookup_store.page(scope, owner, query.id, query.getunicode('character', ''), search, page)
        while data['files'] and lookup_store.prune(
                scope, data['library']['id'], data['files'], data['library']['updated']):
            data = lookup_store.page(scope, owner, query.id, query.getunicode('character', ''), search, page)
    except NotFound as error:
        bottle.abort(404, str(error))
    library = data['library']
    if library['updated']:
        library['updated_label'] = datetime.datetime.fromtimestamp(
            library['updated'], datetime.timezone.utc).strftime('%Y-%m-%d %H:%M UTC')
    for item in data['files']:
        item['name'] = os.path.basename(item['relative'])
        item['directory'] = os.path.join(os.path.basename(item['root']), os.path.dirname(item['relative'])).rstrip('/')
        item['format'] = get_reader_format_from_name(item['name'])
        item['readable'] = item['format'] in READER_SUPPORTED_FORMATS
        item['open_url'] = account_web.app_url('/character-lookup/open') + '?' + urlencode(dict(
            id=library['id'], file=item['id'], version=library['updated'], q=search, page=page,
            character=data['selected']['id']))
    return bottle.template('character_lookup', **data, search=search, page=page, lookup_url=lookup_url,
                           owner=owner, lookup_status={'queued': '等待中', 'running': '预搜索中',
                                                       'ready': '可用', 'failed': '失败'})


@bottle.route('/character-lookup/example')
def character_lookup_example():
    bottle.response.content_type = 'application/json; charset=utf-8'
    bottle.response.set_header('Content-Disposition', 'attachment; filename="wordlist-example.json"')
    return json.dumps(dict(version=1, work='明日方舟示例', characters=[
        dict(id='exusiai', name='能天使', terms=['能天使', '蕾缪乐']),
    ]), ensure_ascii=False, indent=2)


@bottle.post('/character-lookup/upload')
def character_lookup_upload():
    upload = bottle.request.files.get('wordlist')
    if not upload:
        bottle.abort(400, '请选择 JSON 词库文件。')
    config = lookup_config()
    scope = appdata.scope_version(config)
    try:
        payload = parse_wordlist(upload.file.read(MAX_UPLOAD + 1))
        identifier = lookup_store.upload(scope, account_web.current_user()['id'], payload,
                                         bottle.request.forms.get('target'))
    except ValidationError as error:
        bottle.abort(400, str(error))
    except NotFound as error:
        bottle.abort(404, str(error))
    except ConflictError as error:
        bottle.abort(409, str(error))
    lookup_store.kick(scope, config)
    bottle.redirect(lookup_url(id=identifier), 303)


@bottle.route('/character-lookup/open')
def character_lookup_open():
    query = bottle.request.query
    config = get_config()
    # Lookup results include folder indexes. Reader paths and IDs use the logical library.
    scope = appdata.scope_version(lookup_config())
    lookup_store.initialize()
    mode = query.get('mode', 'book')
    if mode not in ('book', 'folder'):
        bottle.abort(400, '无效的阅读模式。')
    try:
        character = query.getunicode('character', '')
        hit = lookup_store.hit(scope, account_web.current_user()['id'], query.id, query.file, character, query.version)
        source = os.path.join(hit['root'], hit['relative'])
        path = file_browser_path(source, config)
        if path != source or not os.path.isfile(path):
            if path == source:
                lookup_store.prune(scope, query.id, [dict(id=query.file, root=hit['root'], relative=hit['relative'])],
                                   query.version)
            raise NotFound('此文件已不存在或已移动。')
        if not os.access(path, os.R_OK):
            bottle.abort(403, '没有读取此文件的权限。')
        format_ = get_reader_format_from_name(path)
        if format_ not in READER_SUPPORTED_FORMATS:
            bottle.abort(400, '此文件暂不支持在线阅读。')
        document = appdata.register_path(path, format=format_, config=config)
    except (NotFound, ValidationError, FileNotFoundError) as error:
        bottle.abort(404, str(error))
    return_to = lookup_url(id=query.id, character=character, q=query.getunicode('q', '')[:120],
                           page=query.get('page', '1')[:7])
    bottle.redirect(account_web.app_url('/reader') + '?' + urlencode(dict(
        document_id=document['id'], mode=mode, resume=0, return_to=return_to)), 303)
#}}}
#{{{ main
TODAY_LIMIT = 6


def recommendation_date():
    return datetime.datetime.now(ZoneInfo('Asia/Shanghai')).date().isoformat()


def today_recommendations(config, advance=False):
    daily_date = recommendation_date()
    batch = account_store.random_batch(account_web.current_user()['id'], daily_date, advance)
    notices = []
    try:
        daily = appdata.daily_recommendations(config, daily_date, TODAY_LIMIT, batch)
    except (bottle.HTTPError, sqlite3.Error):
        daily = []
        notices.append('随机推荐暂时无法加载。')
    try:
        candidates = appdata.search_recommendations(config)
        saved = {item['document_id'] for item in candidates}
    except sqlite3.Error:
        candidates, saved = [], None
        notices.append('搜索推荐暂时无法加载。')
    search = random.sample(candidates, TODAY_LIMIT) if len(candidates) > TODAY_LIMIT else candidates
    try:
        ranking = leaderboard_rows(config, 'week', TODAY_LIMIT)
        ranked = [dict(document_id=row['document_id'], title=row['name'], format=row['format'],
                       folder_name=os.path.basename(os.path.dirname(row['location']) if row.get('grouped')
                                                    else row['location']), reads=row['count'])
                  for row in ranking]
    except sqlite3.Error:
        ranked = []
        notices.append('排行榜推荐暂时无法加载。')

    # Interleave the three lists. A book can have several reasons to appear, but only one card.
    cards = {}
    for index in range(TODAY_LIMIT):
        for source, books in (('random', daily), ('search', search), ('leaderboard', ranked)):
            if index >= len(books):
                continue
            book = books[index]
            key = book['document_id']
            if key not in cards:
                cards[key] = dict(book, primary_source=source, sources={},
                                  on_recommendation=None if saved is None else key in saved)
                stem, extension = os.path.splitext(book['title'])
                if extension.lower() == '.' + book['format']:
                    cards[key]['title'] = stem
            card = cards[key]
            card['sources'][source] = index + 1
            if source == 'search':
                card['source_query'] = book['source_query']
            elif source == 'leaderboard':
                card['reads'] = book['reads']
                if ranking[index].get('grouped'):
                    card['title'] = book['title']
                    card['folder_name'] = book['folder_name']
    return dict(date=daily_date, random_batch=batch, items=list(cards.values()), search_count=len(candidates),
                reader_count=account_store.today_reader_count(appdata.scope(config)), notice=''.join(notices))


@bottle.post('/recommendations/random')
def next_random_batch():
    account_store.random_batch(account_web.current_user()['id'], recommendation_date(), True)
    bottle.redirect(account_web.app_url('/#random-recommendations'), 303)


@bottle.post('/api/today/random')
def next_random_api():
    return json_response(today_recommendations(get_config(), advance=True))


@bottle.get('/api/today')
def today_api():
    return json_response(today_recommendations(get_config()))


@bottle.route('/')
@bottle.view('main')
def main():
    config = get_config()
    today = today_recommendations(config)
    for item in today['items']:
        if item['on_recommendation'] is False:
            item['recommendation_handle'] = account_web.sign_payload(
                {'document_id': item['document_id']}, 'recommendation-add')
    bottle.response.headers['Vary'] = 'Cookie'
    query = get_query(config)
    return dict(dirs=get_dirs(config['dirs'], config['dirdepth'], query['dir']), query=query,
                sorts=SORTS, config=config, today=today, leaderboard_url=leaderboard_url('week'),
                recommendation_refresh=secrets.token_urlsafe(8) if today['search_count'] > TODAY_LIMIT else '')
#}}}
#{{{ results
def search_page(config, query):
    event = appdata.search_event(config, query, event_id=query.get('search_id', ''))
    try:
        res, nres, timer = recoll_search(query)
    except bottle.HTTPError:
        if event:
            account_store.fail_search(account_web.current_user()['id'], event['id'])
        raise
    except ValidationError:
        if event:
            account_store.fail_search(account_web.current_user()['id'], event['id'])
        bottle.abort(400, '查询执行失败，请检查检索表达式和筛选条件')
    recommendation_ids = []
    try:
        # Prepare source paths before the single short registration transaction.
        refs = appdata.register_docs([
            SimpleNamespace(**dict(result, url=result.get('source_url') or result['url'].split('#', 1)[0]))
            for result in res
        ], config)
    except (NotFound, ValidationError, OSError, sqlite3.Error):
        refs = [None] * len(res)
    for result, ref in zip(res, refs):
        try:
            if ref is None:
                raise NotFound('文档不可用')
            result['document_id'] = ref['id']
            result['reader_resumable'] = not bool(ref['ipath'])
            result['reader_format'] = ref['format']
            result['reader_supported'] = ref['format'] in READER_SUPPORTED_FORMATS
            result['shelf_handle'] = account_web.sign_payload({'document_id': ref['id']}, 'shelf-add')
            result['on_shelf'] = account_store.is_on_shelf(account_web.current_user()['id'], ref['id'])
            if result['reader_supported'] and not ref['ipath']:
                result['recommendation_handle'] = account_web.sign_payload({'document_id': ref['id']}, 'recommendation-add')
                recommendation_ids.append(ref['id'])
        except (NotFound, ValidationError, OSError, sqlite3.Error):
            result['document_id'] = None
            bottle.request.environ['recoll.notice'] = '搜索已完成，部分书架操作暂不可用，请稍后重试。'
    appdata.finish_search(event, query, config, nres,
                          random.sample(list(dict.fromkeys(recommendation_ids)), min(3, len(set(recommendation_ids)))))
    return res, nres, timer

def native_page_size(config):
    # Keep native responses bounded even when the Web preference is "all".
    return min(20, config['perpage'] or 20)


@bottle.get('/api/search/options')
def search_options_api():
    config = get_config()
    return json_response({
        'dirs': get_dirs(config['dirs'], config['dirdepth']),
        'default_sort': SORTS[config['defsortidx']][0],
        'page_size': native_page_size(config),
        'locked': bool(config['rclc_nosettings']),
        'stem': bool(config['stem']), 'collapsedups': bool(config['collapsedups']),
    })


@bottle.route('/api/search', method=['GET', 'POST'])
def search_api():
    # A deliberate search uses the same CSRF-protected history path as the Web
    # form. GET is read-only pagination (or an unrecorded search without an ID).
    config = get_config()
    submitted = bottle.request.method == 'POST'
    params = request_json() if submitted else bottle.request.query
    config['perpage'] = native_page_size(config)
    if not config['rclc_nosettings']:
        for key in ('stem', 'collapsedups', 'perpage'):
            if key not in params:
                continue
            value = str(params[key])
            if key == 'perpage':
                if not re.fullmatch(r'[1-9]\d?', value) or int(value) > 20:
                    return json_response({'message': '每页结果数应为 1 至 20。'}, 400)
                config[key] = min(config[key], int(value))
            elif value in ('0', '1'):
                config[key] = int(value)
            else:
                return json_response({'message': '无效搜索设置。'}, 400)
    if submitted:
        fields = {key: params.get(key, '') for key in ('query', 'dir', 'before', 'after', 'sort')}
        if not all(isinstance(value, str) for value in fields.values()) or 'query' not in params:
            return json_response({'message': '检索词和筛选条件必须是文本。'}, 400)
        fields['query'] = fields['query'].strip()
        fields['ascending'] = str(params.get('ascending', 0))
        if fields['ascending'] not in ('0', '1'):
            return json_response({'message': '无效排列顺序。'}, 400)
        fields['highlight'] = 0
        try:
            query = appdata.prepare_search(config, fields)
        except ValidationError as error:
            return json_response({'message': str(error)}, 400)
    else:
        query = get_query(config)
        query['rcludi'] = ''
        query['highlight'] = 0

    query['page'] = max(1, query['page'])
    if not (query['query'].strip() or query['dir'] != '<all>' or query['before'] or query['after']):
        return json_response({'items': [], 'page': 1, 'page_size': config['perpage'], 'total': 0,
                              'next_page': None, 'search_id': ''})
    res, total, _ = search_page(config, query)
    page_size = config['perpage']
    page = query['page']
    items = []
    for index, hit in enumerate(res, start=(page - 1) * page_size):
        supported = hit.get('reader_supported', False)
        source_path = urlunquote(urlsplit(hit['source_url']).path)
        preview_only = supported and not hit['reader_resumable']
        item = {
            'title': hit['label'], 'format': hit.get('reader_format', ''),
            'folder': folder_name(source_path),
            'folder_path': library_location(os.path.dirname(source_path), config['dirs']) if os.path.isabs(source_path) else '',
            'author': hit['author'], 'modified': timestr(hit['mtime'], '%Y-%m-%d') if hit['mtime'] else '',
            'snippet': html_unescape(hit.get('snippet', ''))[:2000],
            'document_id': hit['document_id'] if supported and not preview_only else None,
        }
        if preview_only:
            preview_query = dict(query, resnum=index, rcludi=hit['rcludi'])
            item['preview_url'] = account_web.app_url('/reader') + '?' + urlencode(preview_query)
        items.append(item)
    return json_response({
        'items': items, 'page': page, 'page_size': page_size, 'total': total,
        'next_page': page + 1 if page * page_size < total else None,
        'search_id': query.get('search_id', ''),
    })


@bottle.route('/results')
@bottle.view('results')
def results():
    config = get_config()
    query = get_query(config)
    if not bottle.request.query.page:
        # An explicit page=0 keeps the Web "show all" behavior.
        query['page'] = 1
    qs = query_to_recoll_string(query)
    res, nres, timer = search_page(config, query)
    saved_recommendations = {item['document_id'] for item in account_store.list_recommendations(
        account_web.current_user()['id'], library_key=appdata.scope(config))}
    folder_links = {}
    for result in res:
        result['on_recommendation'] = result.get('document_id') in saved_recommendations
        if result.get('document_id'):
            folder = os.path.dirname(urlunquote(urlsplit(result['source_url']).path))
            if folder not in folder_links:
                try:
                    folder_links[folder] = file_browser_url(file_browser_path(folder, config))
                except bottle.HTTPError:
                    # A single-file library grants no access to its parent.
                    folder_links[folder] = None
            result['folder_url'] = folder_links[folder]
    if config['maxresults'] == 0:
        config['maxresults'] = nres
    if config['perpage'] == 0:
        config['perpage'] = nres
    bottle.response.headers['Vary'] = 'Cookie'
    bottle.response.headers['No-Vary-Search'] = 'key-order'
    return { 'res': res, 'time': timer, 'query': query, 'dirs':
             get_dirs(config['dirs'], config['dirdepth'], query['dir']),
             'qs': qs, 'sorts': SORTS, 'config': config,
             'query_string': bottle.request.query_string, 'nres': nres,
             'notice': bottle.request.environ.get('recoll.notice', '') or
                       ('本次搜索历史尚未保存。' if bottle.request.query.get('history_unsaved') else '')}
#}}}
#{{{ reader page
@bottle.route('/reader')
@bottle.view('reader')
def reader():
    mode = select([bottle.request.query.mode, "book"], [None, ""])
    if mode not in ("book", "folder"):
        bottle.abort(400, "Invalid reader mode")
    search_query = [
        (key, value)
        for key, value in parse_qsl(
            bottle.request.query_string,
            keep_blank_values=True,
            encoding="utf-8",
            errors="strict",
        )
        if key not in ("mode", "resume", "resnum", "rcludi", "document_id", "folder_id", "return_to",
                       "reader_search", "reader_term", "reader_page")
    ]
    results_query_string = urlencode(search_query, doseq=True, encoding='utf-8')
    return_to = bottle.request.query.getunicode('return_to', '')
    if return_to and account_web.safe_next(return_to) == return_to:
        results_url = return_to
    elif results_query_string and query_to_recoll_string(get_query()).strip():
        results_url = account_web.app_url('/results') + '?' + results_query_string
    else:
        results_url = account_web.app_url('/')
    session = account_web.current_session()
    account = {
        'userId': account_web.current_user()['id'], 'sessionId': session['id'],
        'csrf': account_web.csrf_token(), 'settings': account_web.current_settings(),
        'baseUrl': account_web.app_url('/').rstrip('/'),
    }
    reader_config = {
        'mode': mode, 'queryString': bottle.request.query_string,
        'resultsQueryString': results_query_string,
        'apiBase': account_web.app_url('/api/reader'), 'account': account,
        'initialSearch': {
            'query': bottle.request.query.getunicode('reader_search', '')[:200],
            'terms': [str(term)[:200] for term in bottle.request.query.decode('utf-8').getall('reader_term')][:16],
            'pageNumber': select_int([bottle.request.query.get('reader_page')], default=0, minimum=0),
        },
    }
    results_labels = {account_web.app_url('/'): '返回每日推荐',
                      account_web.app_url('/history'): '返回历史记录',
                      account_web.app_url('/bookshelf'): '返回书架',
                      account_web.app_url('/files'): '返回文件浏览',
                      account_web.app_url('/leaderboard'): '返回排行榜',
                      account_web.app_url('/character-lookup'): '返回词库速查'}
    return {
        "mode": mode,
        "query_string": bottle.request.query_string,
        "results_query_string": results_query_string,
        "results_url": results_url,
        "results_label": results_labels.get(urlsplit(results_url).path, '返回搜索结果'),
        'reader_config_json': json.dumps(reader_config, ensure_ascii=True).replace('<', '\\u003c'),
    }
#}}}
#{{{ reader book api
@bottle.route('/api/reader/book')
def reader_book():
    resnum = select_int([bottle.request.query.resnum, -1], default=-1)
    if bottle.request.query.get('document_id'):
        try:
            config = get_config()
            doc = appdata.as_recoll_doc(bottle.request.query.document_id)
        except (NotFound, ValidationError) as exc:
            bottle.abort(404, str(exc))
    else:
        config, query, rclq, db, doc = resolve_doc_from_result_query(resnum)
    if not is_reader_supported_doc(doc):
        bottle.abort(400, "Unsupported format for reader")
    path = get_reader_path_for_doc(doc, config)
    item = build_reader_item(doc, config, path)
    data = {"mode": "book", "book": item}
    if bottle.request.query.get('include_directory') == '1' and item["format"] == "txt":
        try:
            data["directory"] = scan_txt_directory(item, config)
        except (NotFound, ValidationError) as exc:
            bottle.abort(404, str(exc))
    bottle.response.content_type = 'application/json; charset=utf-8'
    return json.dumps(data)
#}}}
#{{{ reader folder api
@bottle.route('/api/reader/folder')
def reader_folder():
    resnum = select_int([bottle.request.query.resnum, -1], default=-1)
    root_dir = None
    if bottle.request.query.get('folder_id'):
        try:
            config = get_config()
            folder = appdata.folder(bottle.request.query.folder_id, config)
            root_dir = folder['source_path']
            doc = None
        except (NotFound, ValidationError) as exc:
            bottle.abort(404, str(exc))
    elif bottle.request.query.get('document_id'):
        try:
            config = get_config()
            doc = appdata.as_recoll_doc(bottle.request.query.document_id)
        except (NotFound, ValidationError) as exc:
            bottle.abort(404, str(exc))
    else:
        config, query, rclq, db, doc = resolve_doc_from_result_query(resnum)
    if doc is not None and not is_reader_supported_doc(doc):
        bottle.abort(400, "Unsupported format for reader")
    try:
        folder_data = scan_reader_folder(doc, config, root_dir=root_dir)
    except (NotFound, ValidationError) as exc:
        bottle.abort(404, str(exc))
    return json_response(folder_data)
#}}}
#{{{ reader file api
@bottle.route('/api/reader/file/<token>')
def reader_file(token):
    payload = read_reader_token(token)
    if not payload:
        bottle.abort(403, "Invalid or expired reader token")
    config = get_config()
    path = payload["path"]
    if not is_allowed_reader_path(path, config):
        bottle.abort(403, "Reader access denied")
    if not os.path.isfile(path):
        bottle.abort(404, "Reader file not found")
    name = payload.get("name") or os.path.basename(path)
    mimetype = payload.get("mimetype") or ""
    if not mimetype:
        ext = get_reader_format_from_name(name)
        mimetype_map = {
            "txt": "text/plain",
            "md": "text/markdown",
            "html": "text/html",
            "htm": "text/html",
            "xhtml": "application/xhtml+xml",
            "xml": "application/xml",
            "mhtml": "multipart/related",
            "epub": "application/epub+zip",
            "pdf": "application/pdf",
            "fb2": "application/x-fictionbook+xml",
            "chm": "application/vnd.ms-htmlhelp",
            "docx": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "mobi": "application/x-mobipocket-ebook",
            "azw": "application/vnd.amazon.ebook",
            "azw3": "application/vnd.amazon.ebook",
            "cbz": "application/x-cbz",
            "cbr": "application/x-cbr",
            "cbt": "application/x-cbt",
            "cb7": "application/x-cb7",
        }
        mimetype = mimetype_map.get(ext, "application/octet-stream")
    return bottle.static_file(os.path.basename(path), root=os.path.dirname(path),
                              mimetype=mimetype, etag=False,
                              headers={'Cache-Control': 'private, no-store'})
#}}}
#{{{ reader txt manifest api
@bottle.route('/api/reader/txt/<token>/manifest')
def reader_txt_manifest(token):
    payload = read_reader_token(token)
    if not payload:
        bottle.abort(403, "Invalid or expired reader token")
    config = get_config()
    path = payload["path"]
    if not is_allowed_reader_path(path, config):
        bottle.abort(403, "Reader access denied")
    if not os.path.isfile(path):
        bottle.abort(404, "Reader file not found")
    source_format = get_reader_format_from_name(payload.get("name") or path, payload.get("mimetype", ""))
    if source_format not in ('txt', 'docx'):
        bottle.abort(400, "Not a text reader document")

    manifest = ensure_txt_cache(path, source_format)
    paths = get_txt_cache_paths(path)
    title = payload.get("name") or os.path.splitext(os.path.basename(path))[0]
    chunks = [
        {
            "index": item["index"],
            "start": item["start"],
            "end": item["end"],
            "byteLength": item["byteLength"],
        }
        for item in manifest.get("chunks", [])
    ]
    bottle.response.content_type = 'application/json; charset=utf-8'
    return json.dumps(
        {
            "format": "txt",
            "title": title,
            "path": payload.get('name', '') if bottle.request.environ.get('recoll.share') else path,
            "size": manifest.get("size", 0),
            "charset": manifest.get("charset", "utf-8"),
            "chunkCount": manifest.get("chunkCount", 0),
            "chunkWindowMounted": 2,
            "chunkWindowPrefetch": 4,
            "estimatedCharsPerChunk": manifest.get("estimatedCharsPerChunk", 0),
            "chunks": chunks,
            "toc": manifest.get("toc", []),
            "contentUrl": account_web.app_url(f"/api/reader/txt/{urlquote(token)}/chunk"),
            "cacheKey": paths["key"],
        },
        ensure_ascii=False,
    )
#}}}
#{{{ reader txt chunk api
@bottle.route('/api/reader/txt/<token>/chunk/<index:int>')
def reader_txt_chunk(token, index):
    payload = read_reader_token(token)
    if not payload:
        bottle.abort(403, "Invalid or expired reader token")
    config = get_config()
    path = payload["path"]
    if not is_allowed_reader_path(path, config):
        bottle.abort(403, "Reader access denied")
    if not os.path.isfile(path):
        bottle.abort(404, "Reader file not found")
    source_format = get_reader_format_from_name(payload.get("name") or path, payload.get("mimetype", ""))
    if source_format not in ('txt', 'docx'):
        bottle.abort(400, "Not a text reader document")

    manifest = ensure_txt_cache(path, source_format)
    chunks = manifest.get("chunks", [])
    if index < 0 or index >= len(chunks):
        bottle.abort(404, "TXT chunk not found")
    chunk = chunks[index]
    content_path = get_txt_cache_paths(path)["content_path"]
    with open(content_path, "rb") as handle:
      handle.seek(int(chunk["start"]))
      raw = handle.read(int(chunk["end"]) - int(chunk["start"]))
    text = raw.decode(manifest.get("charset", "utf-8"), errors="replace")
    bottle.response.content_type = 'application/json; charset=utf-8'
    return json.dumps(
        {
            "index": int(chunk["index"]),
            "start": int(chunk["start"]),
            "end": int(chunk["end"]),
            "text": text,
            "hasPrev": index > 0,
            "hasNext": index < len(chunks) - 1,
        },
        ensure_ascii=False,
    )
#}}}
def reader_chapter_source(token, kind):
    payload = read_reader_token(token)
    if not payload:
        bottle.abort(403, "Invalid or expired reader token")
    config = get_config()
    path = payload["path"]
    if not is_allowed_reader_path(path, config):
        bottle.abort(403, "Reader access denied")
    if not os.path.isfile(path):
        bottle.abort(404, "Reader file not found")
    format_ = get_reader_format_from_name(payload.get('name') or path, payload.get('mimetype', ''))
    if kind == 'markup':
        if format_ not in MARKUP_FORMATS:
            bottle.abort(400, 'Not an HTML or Markdown document')
        from reader_markup import cached_book
        cache = READER_MARKUP_CACHE_ROOT / (chapter_cache_key(path) + '.zip')
        try:
            return cached_book(path, format_, cache)
        except (ValueError, LookupError) as error:
            bottle.abort(422, f'无法读取图文正文：{error}')
    if format_ != 'epub':
        bottle.abort(400, "Not an EPUB document")
    return path


#{{{ reader chapter manifest api
@bottle.route('/api/reader/<kind:re:epub|markup>/<token>/manifest')
def reader_chapter_manifest(token, kind):
    path = reader_chapter_source(token, kind)
    if kind == 'markup':
        with zipfile.ZipFile(path) as archive:
            manifest = json.loads(archive.read('manifest.json'))
    else:
        manifest = ensure_epub_cache(path)
    content_prefix = account_web.app_url(f"/api/reader/{kind}/{urlquote(token)}/content")
    chapters = [
        {
            "label": item.get("label", "Untitled"),
            "href": item.get("href", ""),
            "url": build_reader_content_url(content_prefix, item.get("href", "")),
            "size": int(item.get("size", 0) or 0),
            "mediaType": item.get("mediaType", ""),
        }
        for item in manifest.get("chapters", [])
        if item.get("href")
    ]
    bottle.response.content_type = 'application/json; charset=utf-8'
    return json.dumps(
        {
            "title": manifest.get("title") or os.path.splitext(os.path.basename(path))[0],
            "startPath": manifest.get("start_path", ""),
            "startUrl": build_reader_content_url(content_prefix, manifest.get("start_path", "")),
            "contentBaseUrl": f"{content_prefix}/",
            "toc": manifest.get("toc", []),
            "chapters": chapters,
            **({'fragments': manifest['fragments']} if kind == 'markup' else {}),
            "count": len(chapters),
        },
        ensure_ascii=False,
    )
#}}}
#{{{ reader epub content api
@bottle.route('/api/reader/<kind:re:epub|markup>/<token>/content')
@bottle.route('/api/reader/<kind:re:epub|markup>/<token>/content/<relpath:path>')
def reader_chapter_content(token, kind, relpath=""):
    path = reader_chapter_source(token, kind)
    if kind == 'markup':
        member = relpath or 'section-0.html'
        if not re.fullmatch(r'section-[0-9]+\.html', member):
            bottle.abort(404, 'Section not found')
        base = html_escape(account_web.app_url(f'/api/reader/file/{urlquote(token)}')).encode('utf-8')
        with zipfile.ZipFile(path) as archive:
            try:
                body = archive.read(member)
            except KeyError:
                bottle.abort(404, 'Section not found')
            head = archive.read('head').replace(b'<base href="">', b'<base href="' + base + b'">', 1)
        bottle.response.content_type = 'text/html; charset=utf-8'
        return head + body + b'</html>'

    manifest = ensure_epub_cache(path)
    requested = normalize_reader_relpath(relpath) or normalize_reader_relpath(manifest.get("start_path", ""))
    member_name = epub_href_to_zip_member("", requested)
    if not member_name:
        bottle.abort(404, "EPUB entry not found")
    try:
        with zipfile.ZipFile(path) as zipf:
            if member_name not in zipf.namelist():
                lower_map = {name.lower(): name for name in zipf.namelist()}
                member_name = lower_map.get(member_name.lower(), "")
            if not member_name:
                bottle.abort(404, "EPUB entry not found")
            raw = zipf.read(member_name)
    except KeyError:
        bottle.abort(404, "EPUB entry not found")

    mimetype, encoding = mimetypes.guess_type(member_name)
    ext = os.path.splitext(member_name)[1].lower()
    if ext in (".html", ".htm", ".xhtml"):
        mimetype = "text/html"
    elif ext == ".css":
        mimetype = "text/css"
    elif ext == ".js":
        mimetype = "application/javascript"
    elif ext == ".svg":
        mimetype = "image/svg+xml"
    bottle.response.content_type = mimetype or "application/octet-stream"
    if encoding:
        bottle.response.content_type = f"{mimetype}; charset={encoding}"
    bottle.response.headers['Cache-Control'] = 'private, no-store'
    bottle.response.headers['Content-Length'] = len(raw)
    return raw
#}}}
#{{{ reader chm manifest api
@bottle.route('/api/reader/chm/<token>/manifest')
def reader_chm_manifest(token):
    payload = read_reader_token(token)
    if not payload:
        bottle.abort(403, "Invalid or expired reader token")
    config = get_config()
    path = payload["path"]
    if not is_allowed_reader_path(path, config):
        bottle.abort(403, "Reader access denied")
    if not os.path.isfile(path):
        bottle.abort(404, "Reader file not found")
    if get_reader_format_from_name(payload.get("name") or path, payload.get("mimetype", "")) != "chm":
        bottle.abort(400, "Not a CHM document")

    files_root, manifest = get_reader_chm_content_root(path)
    content_prefix = account_web.app_url(f"/api/reader/chm/{urlquote(token)}/content")
    render_channel = secrets.token_urlsafe(24)
    render_ticket = (token + '.' + render_channel if bottle.request.environ.get('recoll.share') else
                     account_web.sign_payload(
                         {'document_id': payload['document_id'], 'channel': render_channel}, 'chm-render'))
    render_prefix = account_web.app_url(f"/api/reader/chm-render/{urlquote(render_ticket)}/content")
    toc = [
        {
            "label": item.get("label", "Untitled"),
            "href": item.get("href", ""),
            "depth": int(item.get("depth", 0) or 0),
            "url": build_reader_content_url(content_prefix, item.get("href", "")),
        }
        for item in manifest.get("toc", [])
        if item.get("href")
    ]
    title = manifest.get("title") or os.path.splitext(os.path.basename(path))[0]
    bottle.response.content_type = 'application/json; charset=utf-8'
    return json.dumps(
        {
            "title": title,
            "startPath": manifest.get("start_path", ""),
            "startUrl": build_reader_content_url(content_prefix, manifest.get("start_path", "")),
            "contentBaseUrl": f"{content_prefix}/",
            "renderBaseUrl": f"{render_prefix}/",
            "renderStartUrl": build_reader_content_url(render_prefix, manifest.get("start_path", "")),
            "renderChannel": render_channel,
            "toc": toc,
            "count": len(toc),
        },
        ensure_ascii=False,
    )
#}}}
def rewrite_chm_html_urls(raw_bytes, token=None, prefix=None):
    """Rewrite absolute paths in CHM HTML content to route through the API.
    Operates at byte level to preserve the original encoding of the file."""
    prefix_bytes = (prefix if prefix is not None else
                    account_web.app_url(f'/api/reader/chm/{urlquote(token)}/content')).encode('utf-8')

    def replace_url(match):
        return match.group(1) + b'=' + match.group(2) + prefix_bytes + match.group(3) + match.group(2)

    return re.sub(
        rb'(src|href|action)=("|\')(/[^"\'#][^"\']*?)\2',
        replace_url,
        raw_bytes,
        flags=re.IGNORECASE,
    )

CHARSET_RE = re.compile(
    rb'<meta[^>]+(?:charset=["\']?([^"\';>\s]+)|content=["\'][^"\']*charset=([^"\';>\s]+))',
    re.IGNORECASE,
)

def detect_chm_html_mimetype(raw, fallback="text/html"):
    """Detect charset from HTML meta tag and return Content-Type with charset."""
    match = CHARSET_RE.search(raw)
    charset = None
    if match:
        charset = (match.group(1) or match.group(2) or b"").decode('ascii', errors='ignore').strip()
    if charset and charset.lower() in CHARSET_ALIASES:
        charset = CHARSET_ALIASES[charset.lower()]
    if charset and charset.isascii() and len(charset) < 32:
        return f"{fallback}; charset={charset.lower()}"
    return fallback

CHARSET_ALIASES = {
    "gb2312": "gbk",
    "gb_2312": "gbk",
    "gb-2312": "gbk",
    "gb2312-80": "gbk",
    "gbk": "gbk",
    "gb18030": "gb18030",
    "big5": "big5",
    "big-5": "big5",
    "shift_jis": "shift_jis",
    "shift-jis": "shift_jis",
    "euc-jp": "euc-jp",
    "euc_kr": "euc-kr",
    "euc-kr": "euc-kr",
}

#{{{ reader chm content api
@bottle.route('/api/reader/chm/<token>/content')
@bottle.route('/api/reader/chm/<token>/content/<relpath:path>')
def reader_chm_content(token, relpath=""):
    payload = read_reader_token(token)
    if not payload:
        bottle.abort(403, "Invalid or expired reader token")
    config = get_config()
    path = payload["path"]
    if not is_allowed_reader_path(path, config):
        bottle.abort(403, "Reader access denied")
    if not os.path.isfile(path):
        bottle.abort(404, "Reader file not found")
    if get_reader_format_from_name(payload.get("name") or path, payload.get("mimetype", "")) != "chm":
        bottle.abort(400, "Not a CHM document")

    files_root, manifest = get_reader_chm_content_root(path)
    file_path, resolved_relpath = resolve_chm_content_file(files_root, manifest, relpath)
    if not file_path:
        bottle.abort(404, "CHM entry not found")

    mimetype, encoding = mimetypes.guess_type(file_path)
    ext = os.path.splitext(file_path)[1].lower()
    if ext in (".html", ".htm", ".hhc"):
        mimetype = "text/html"
    elif ext == ".css":
        mimetype = "text/css"
    elif ext == ".js":
        mimetype = "application/javascript"
    elif ext == ".svg":
        mimetype = "image/svg+xml"
    elif ext == ".xhtml":
        mimetype = "application/xhtml+xml"
    bottle.response.content_type = mimetype or "application/octet-stream"
    bottle.response.headers['Cache-Control'] = 'private, no-store'
    bottle.response.headers['X-Reader-Path'] = resolved_relpath
    with open(file_path, 'rb') as handle:
        raw = handle.read()
    if ext in (".html", ".htm", ".hhc", ".xhtml"):
        raw = rewrite_chm_html_urls(raw, token)
        mimetype = detect_chm_html_mimetype(raw, mimetype)
        bottle.response.content_type = mimetype
    bottle.response.headers['Content-Length'] = len(raw)
    return raw
#}}}

def chm_resource_session():
    """Cookie-free authentication is confined to this one read-only route."""
    if bottle.request.method not in ('GET', 'HEAD'):
        return None
    match = re.fullmatch(r'/api/reader/chm-render/([A-Za-z0-9_-]+\.[A-Za-z0-9_-]+)/content(?:/.*)?',
                         bottle.request.path)
    return account_web.chm_render_session(match.group(1), account_store) if match else None


def chm_script_charset(raw):
    try:
        raw.decode('utf-8-sig')
        return 'utf-8'
    except UnicodeDecodeError:
        return 'gb18030'


def chm_render_origin():
    parts = bottle.request.urlparts
    if parts.scheme not in ('http', 'https') or not re.fullmatch(
            r'(?:[A-Za-z0-9.-]+|\[[A-Fa-f0-9:]+\])(?::[0-9]{1,5})?', parts.netloc):
        bottle.abort(400, 'Invalid request origin')
    try:
        port = parts.port
    except ValueError:
        bottle.abort(400, 'Invalid request origin')
    host = parts.hostname
    if ':' in host:
        host = f'[{host}]'
    suffix = f':{port}' if port and port != (443 if parts.scheme == 'https' else 80) else ''
    return f'{parts.scheme}://{host}{suffix}'


def inject_chm_bridge(raw, render_base, channel, origin):
    """Add the reader bridge to response bytes; cached archive entries stay intact."""
    script_url = origin + account_web.app_url('/static/reader/chm-bridge.js')
    attrs = {'src': script_url, 'data-chm-root': render_base,
             'data-chm-channel': channel, 'data-chm-origin': origin}
    bridge = ('<script ' + ' '.join(f'{key}="{html_escape(value, quote=True)}"'
                                   for key, value in attrs.items()) + '></script>').encode('ascii')
    # Fetch Metadata is absent on ordinary LAN HTTP. A synchronous guard also
    # protects direct top-level visits there, before the external bridge loads.
    # CSP policies accumulate: the meta policy cannot be removed by book code.
    guard = (b"<script>(function(){if(window===window.top){var chmPolicy=document.createElement('meta');"
             b"chmPolicy.httpEquiv='Content-Security-Policy';"
             b'chmPolicy.content="default-src \'none\'; script-src \'none\'; frame-src \'none\'; '
             b'connect-src \'none\'; object-src \'none\'";document.head.appendChild(chmPolicy);}})();</script>')
    # Keep only inert leading markup before the guard, including the doctype
    # that controls standards/quirks mode. Never search for a later <head>:
    # a book can have executable event handlers or frames before that element.
    offset = 3 if raw.startswith(b'\xef\xbb\xbf') else 0
    while True:
        whitespace = re.match(rb'\s*', raw[offset:])
        offset += whitespace.end()
        if not raw.startswith(b'<!--', offset):
            break
        end = raw.find(b'-->', offset + 4)
        if end < 0:
            break
        comment = raw[offset + 4:end]
        # Malformed HTML comments can close early (<!--> or --!>). Do not
        # preserve those before the guard merely because a later --> exists.
        if comment.startswith((b'>', b'->')) or b'--' in comment:
            break
        offset = end + 3
    quoted_id = rb'(?:"[^"]*"|\'[^\']*\')'
    doctype = re.match(rb'<!doctype\s+html(?:\s+(?:public\s+' + quoted_id +
                       rb'(?:\s+' + quoted_id + rb')?|system\s+' + quoted_id + rb'))?\s*>',
                       raw[offset:], re.I)
    if doctype:
        offset += doctype.end()
    return raw[:offset] + b'<head>' + guard + bridge + b'</head>' + raw[offset:]


@bottle.route('/api/reader/chm-render/<ticket>/content')
@bottle.route('/api/reader/chm-render/<ticket>/content/<relpath:path>')
def reader_chm_render_content(ticket, relpath=''):
    payload = (sharelinks.resource_payload(ticket, render=True) if ticket.startswith('share.') else
               account_web.read_payload(ticket, 'chm-render'))
    if not isinstance(payload, dict) or not payload.get('channel'):
        bottle.abort(403, 'Invalid or expired CHM render ticket')
    try:
        document = appdata.document(payload['document_id'])
    except (KeyError, NotFound, ValidationError):
        bottle.abort(404, 'CHM document unavailable')
    if document['format'] != 'chm':
        bottle.abort(400, 'Not a CHM document')
    files_root, manifest = get_reader_chm_content_root(document['source_path'])
    file_path, resolved_relpath = resolve_chm_content_file(files_root, manifest, relpath)
    if not file_path:
        bottle.abort(404, 'CHM entry not found')
    with open(file_path, 'rb') as handle:
        raw = handle.read()
    origin = chm_render_origin()
    prefix = account_web.app_url(f'/api/reader/chm-render/{urlquote(ticket)}/content')
    render_base = origin + prefix + '/'
    bridge_url = origin + account_web.app_url('/static/reader/chm-bridge.js')
    fetch_destination = bottle.request.headers.get('Sec-Fetch-Dest', '')
    # Non-localhost HTTP browsers omit Sec-Fetch-* even for frames/scripts.
    # Explicit top-level navigations stay inert; the guard covers absent hints.
    framed_document = fetch_destination in ('', 'iframe', 'frame')
    script_policy = f"'unsafe-inline' {render_base} {bridge_url}" if framed_document else "'none'"
    frame_policy = render_base if framed_document else "'none'"
    bottle.request.environ['recoll.chm_render_policy'] = (
        ("sandbox allow-scripts; " if framed_document else "sandbox; ") + "default-src 'none'; "
        f"script-src {script_policy}; "
        f"style-src 'unsafe-inline' {render_base}; img-src {render_base} data: blob:; "
        f"font-src {render_base} data:; media-src {render_base} blob:; frame-src {frame_policy}; "
        "connect-src 'none'; object-src 'none'; worker-src 'none'; base-uri 'none'; form-action 'none'")
    extension = os.path.splitext(file_path)[1].lower()
    mimetype = mimetypes.guess_type(file_path)[0] or 'application/octet-stream'
    if extension in ('.html', '.htm', '.hhc', '.xhtml'):
        mimetype = detect_chm_html_mimetype(raw, 'text/html')
        if ';' not in mimetype:
            mimetype += '; charset=' + chm_script_charset(raw)
        raw = rewrite_chm_html_urls(raw, prefix=prefix)
        if framed_document:
            raw = inject_chm_bridge(raw, render_base, payload['channel'], origin)
    elif extension == '.js' or (extension == '.txt' and fetch_destination in ('', 'script')):
        mimetype = 'application/javascript; charset=' + chm_script_charset(raw)
    bottle.response.content_type = mimetype
    bottle.response.headers['X-Reader-Path'] = resolved_relpath
    bottle.response.headers['Content-Length'] = len(raw)
    return raw

#{{{ preview
def convert_word_preview(path):
    try:
        with tempfile.TemporaryDirectory(prefix='recoll-word-', dir=g_tmpdir) as directory:
            output = Path(directory)
            profile = (output / 'profile').as_uri()
            subprocess.run([
                'soffice', '--headless', '--safe-mode', '--norestore',
                f'-env:UserInstallation={profile}',
                '--convert-to', 'html:HTML (StarWriter):EmbedImages', '--outdir', directory, path,
            ], check=True, capture_output=True, timeout=30)
            text = (output / Path(path).with_suffix('.html').name).read_text(encoding='utf-8')
    except (OSError, subprocess.SubprocessError) as exc:
        msg(f'Word preview conversion failed: {exc}')
        bottle.abort(422, 'Word 文档预览转换失败，请下载原文件查看')
    return text.replace('<head>', '<head><meta name="viewport" content="width=device-width, initial-scale=1">'
                        '<style>img{max-width:100%;height:auto}</style>', 1)


@bottle.route('/preview/<resnum:int>')
def preview(resnum):
    config, query, rclq, db, doc = resolve_doc_from_result_query(resnum)
    if doc.mimetype == 'application/msword' and not doc.ipath:
        # Recoll's text extractor omits embedded Word images from the preview.
        text = convert_word_preview(normalize_file_path(doc.url))
        ishtml = True
    else:
        tdoc = rclextract.Extractor(doc).textextract(doc.ipath)
        text = tdoc.text
        ishtml = tdoc.mimetype == 'text/html'
    bottle.response.content_type = 'text/html; charset=utf-8' if ishtml else 'text/plain; charset=utf-8'
    if 'highlight' in query and query['highlight']:
        hl = HlMeths()
        txt = rclq.highlight(text, ishtml=ishtml, methods=hl)
        pos = txt.find('<head>')
        ssref = '<link rel="stylesheet" type="text/css" href="../static/style.css">'
        if pos >= 0:
            txt = txt[0:pos+6] + ssref + txt[pos+6:]
        else:
            txt = '<html><head>' + ssref + \
                '<meta http-equiv="Content-Type" content="text/html; charset=UTF-8"></head><body>'+ \
                txt
        bottle.response.content_type = 'text/html; charset=utf-8'
        return txt
    bottle.response.headers['Vary'] = 'Cookie'
    bottle.response.headers['No-Vary-Search'] = 'key-order'
    return text
#}}}
#{{{ download
def original_attachment(path):
    name = os.path.basename(path)
    return bottle.static_file(name, root=os.path.dirname(path), mimetype='application/octet-stream',
                              etag=False, headers={
                                  'Content-Disposition': "attachment; filename*=UTF-8''" + urlquote(name, safe=''),
                                  'Cache-Control': 'private, no-store',
                              })


@bottle.get('/download/file')
def download_file():
    path, _ = file_browser_source(get_config())
    return original_attachment(path)


@bottle.get('/download/book/<document_id>')
def download_book(document_id):
    try:
        doc = appdata.document(document_id)
    except (NotFound, ValidationError) as exc:
        bottle.abort(404, str(exc))
    if doc['format'] not in READER_SUPPORTED_FORMATS:
        bottle.abort(400, '此文件暂不支持下载')
    return original_attachment(doc['source_path'])


@bottle.route('/download/<resnum:int>')
def edit(resnum):
    config, query, rclq, db, doc = resolve_doc_from_result_query(resnum)
    source = normalize_file_path(doc.url)
    filename = doc.filename if "filename" in doc.keys() else os.path.basename(source)
    pagenum = -1
    try:
        # Note: getfirstmatchpage is only available from recoll 1.44
        pagenum, term = rclq.getfirstmatchpage(doc)
    except:
        pass
    if pagenum != -1 and doc.mimetype == 'application/pdf' and not doc.ipath:
        token = make_reader_token(source, doc.mimetype, filename)
        bottle.redirect(account_web.app_url('/staticdoc/' + token) +
                        '#page=%s&search=%s' % (pagenum, urlquote(term)), 303)
    xt = rclextract.Extractor(doc)
    path = os.fsdecode(xt.idoctofile(doc.ipath, doc.mimetype))
    # The extractor may return a temporary file; it is never exposed as a directory.
    # Only the document authorized above can reach this response.
    result = bottle.static_file(os.path.basename(path), root=os.path.dirname(path),
                                mimetype=doc.mimetype, download=filename, etag=False,
                                headers={'Cache-Control': 'private, no-store'})
    # static_file has opened its response body already. On this Unix service an
    # extracted temporary file can be unlinked while that descriptor streams it.
    temporary_root = os.path.realpath(g_tmpdir or tempfile.gettempdir())
    extracted_path = os.path.realpath(path)
    if (extracted_path != os.path.realpath(source) and
            os.path.commonpath([extracted_path, temporary_root]) == temporary_root):
        try:
            os.unlink(path)
        except OSError:
            pass
    return result

        
#}}}
#{{{ json
@bottle.route('/json')
def get_json():
    config = get_config()
    if config['rclc_nojsoncsv']:
        bottle.abort(403, '结果导出已被管理员禁用')
    query = get_query(config)
    qs = query_to_recoll_string(query)
    bottle.response.headers['Vary'] = 'Cookie'
    bottle.response.headers['No-Vary-Search'] = 'key-order'
    bottle.response.headers['Content-Type'] = 'application/json'
    bottle.response.headers['Content-Disposition'] = \
      'attachment; filename=recoll-%s.json' % normalise_filename(qs)
    res, nres, timer = recoll_search(query)
    ures = []
    for d in res:
        ud={}
        for f,v in d.items():
            ud[f] = v
        ures.append(ud)
    res = ures
    return json.dumps({ 'query': query, 'results': res })
#}}}
#{{{ csv
@bottle.route('/csv')
def get_csv():
    config = get_config()
    if config['rclc_nojsoncsv']:
        bottle.abort(403, '结果导出已被管理员禁用')
    query = get_query(config)
    query['page'] = 0
    query['snippets'] = 0
    qs = query_to_recoll_string(query)
    bottle.response.headers['Vary'] = 'Cookie'
    bottle.response.headers['No-Vary-Search'] = 'key-order'
    bottle.response.headers['Content-Type'] = 'text/csv'
    bottle.response.headers['Content-Disposition'] = \
      'attachment; filename=recoll-%s.csv' % normalise_filename(qs)
    res, nres, timer = recoll_search(query)
    si = io.StringIO()
    cw = csv.writer(si)
    fields = config['csvfields'].split()
    cw.writerow(fields)
    for doc in res:
        row = []
        for f in fields:
            if f in doc:
                row.append(doc[f])
            else:
                row.append('')
        cw.writerow(row)
    return si.getvalue().strip("\r\n")
#}}}
#{{{ settings/set
@bottle.route('/settings')
@bottle.view('settings')
def settings():
    config = get_config()
    if config['rclc_nosettings']:
        bottle.abort(403, '搜索设置已被管理员锁定')
    return config

@bottle.route('/set', method='POST')
def set_settings():
    config = get_config()
    try:
        forms = bottle.request.forms.decode('utf-8')
    except UnicodeError:
        bottle.abort(400, '设置必须使用 UTF-8 编码')
    if config['rclc_nosettings']:
        bottle.abort(403, '搜索设置已被管理员锁定')
    editable = ('stem', 'collapsedups', 'maxresults', 'perpage', 'context', 'maxchars',
                'timefmt', 'dirdepth', 'title_link', 'csvfields')
    preferences = {key: forms.get(key) for key in editable if key in forms}
    for key in preferences.keys() & INTEGER_PREFERENCES.keys():
        value = preferences[key]
        if not re.fullmatch(r'\d+', value):
            bottle.abort(400, '设置 %s 必须是整数' % key)
        preferences[key] = int(value)
    if 'csvfields' in preferences:
        preferences['csvfields'] = ' '.join(x for x in preferences['csvfields'].split() if x in FIELDS)
    mounts = {}
    for d in config['dirs']:
        value = forms.get('mount_%s' % d, '')
        if value and (len(value) > 4096 or urlsplit(value).scheme not in ('file', 'http', 'https', 'ftp', 'local-file')):
            bottle.abort(400, '不支持的路径映射协议')
        mounts[d] = value
    try:
        account_store.save_settings(account_web.current_user()['id'], preferences=preferences)
    except ValidationError as exc:
        bottle.abort(400, str(exc))
    for d, value in mounts.items():
        cookie_name = 'mount_%s_%s' % (account_web.current_user()['id'], urlquote(d, ''))
        bottle.response.set_cookie(cookie_name, account_web.sign_payload({'url': value}, 'device-mount', ttl=86400*30),
                                   path=account_web.app_url('/'), max_age=86400*30,
                                   httponly=True, samesite='Lax', secure=bottle.request.urlparts.scheme == 'https')
    bottle.redirect(account_web.app_url('/'), 303)
#}}}
#{{{ osd
@bottle.route('/osd.xml')
@bottle.view('osd')
def main():
    #config = get_config()
    url = bottle.request.urlparts
    url = '%s://%s%s' % (url.scheme, url.netloc, bottle.request.environ.get('SCRIPT_NAME', '').rstrip('/'))
    return {'url': url}
#}}}


@bottle.hook('before_request')
def limit_wordlist_upload():
    if bottle.request.path == '/character-lookup/upload' and bottle.request.method == 'POST':
        if not 0 <= bottle.request.content_length <= MAX_UPLOAD + 8192:
            bottle.abort(413, '词库文件不能超过 512 KiB。')


def index_refresh(selected='', directory=''):
    config = get_config()
    folders = config['folder_indexes']
    if folders and not selected and os.path.isabs(directory):
        path = Path(directory).resolve()
        selected = next((root for root in folders if path.is_relative_to(root)), '')
    if selected and selected not in folders:
        bottle.abort(400, '无效的索引目录。')
    return IndexRefresh(account_store.path, config['confdir'], config['extraconfdirs'],
                        folder_indexes=folders, selected=selected)


account_web.install(bottle.default_app(), account_store, callbacks={
    'settings_locked': lambda: bool(get_config()['rclc_nosettings']),
    'legacy_import': lambda data: appdata.import_legacy(data),
    'chm_resource_session': chm_resource_session,
    'public_share_request': lambda: sharelinks.public_request(),
    'index_refresh': index_refresh,
})
appdata = ApplicationData(bottle.default_app(), account_store, sys.modules[__name__])
sharelinks = ShareLinks(bottle.default_app(), account_store, sys.modules[__name__], appdata)


@bottle.hook('after_request')
def protect_document_responses():
    path = bottle.request.path
    if path.startswith('/api/reader/chm-render/'):
        bottle.response.headers['Content-Security-Policy'] = bottle.request.environ.get(
            'recoll.chm_render_policy', "sandbox; default-src 'none'; form-action 'none'")
    if path == '/reader' or re.fullmatch(r'/s/[A-Za-z0-9_-]{64}', path):
        # Generated about:blank/blob reader frames inherit this policy, unlike
        # the CSP on the source file fetched as an ArrayBuffer by the engine.
        bottle.response.headers['Content-Security-Policy'] = (
            "default-src 'self'; script-src 'self' 'unsafe-inline' 'wasm-unsafe-eval'; "
            "style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; "
            "font-src 'self' data: blob:; media-src 'self' blob:; connect-src 'self' blob:; "
            "worker-src 'self' blob:; frame-src 'self' blob:; object-src 'none'; "
            "base-uri 'self'; form-action 'self'")
    if (path.startswith(('/preview/', '/download/', '/staticdoc/', '/api/reader/file/')) or
            (path.startswith(('/api/reader/epub/', '/api/reader/markup/', '/api/reader/chm/')) and '/content' in path)):
        bottle.response.headers['Content-Security-Policy'] = (
            "sandbox allow-same-origin; default-src 'none'; script-src 'none'; "
            "style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; "
            "font-src 'self' data:; media-src 'self' blob:; connect-src 'none'; "
            "object-src 'none'; frame-src 'none'; base-uri 'self'; form-action 'none'")
        bottle.response.headers['Cache-Control'] = 'private, no-store'
        bottle.response.headers['X-Content-Type-Options'] = 'nosniff'

# vim: fdm=marker:tw=80:ts=4:sw=4:sts=4:et
