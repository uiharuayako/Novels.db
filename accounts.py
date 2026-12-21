"""Local multi-account storage. Does not import Bottle or Recoll.

Initialize explicitly with ``python manage.py init`` before starting workers.
Each method opens its own short-lived connection; hashes run outside transactions.
"""
import base64
import contextlib
import fcntl
import hashlib
import hmac
import json
import math
import os
import re
import secrets
import sqlite3
import time
import unicodedata
import uuid
from pathlib import Path

from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError, VerifyMismatchError
from cryptography.fernet import Fernet, InvalidToken

SCHEMA_VERSION = 1
DAY = 86400
PASSWORDS = PasswordHasher(time_cost=2, memory_cost=19456, parallelism=1)
USERNAME = re.compile(r"^[A-Za-z0-9_.-]{3,32}$")
FLAGS = ("search_history_enabled", "reading_history_enabled", "progress_sync_enabled")
EPOCHS = ("search_epoch", "reading_epoch", "progress_epoch")
FORMATS = {"txt", "epub", "chm", "pdf", "html", "htm", "xhtml", "xml", "md", "mhtml", "mobi", "azw", "azw3", "fb2", "docx", "cbz", "cbr", "cbt", "cb7"}
INTEGER_PREFERENCES = {"context": (0, 500), "stem": (0, 1), "dirdepth": (0, 5), "maxchars": (0, 20000), "maxresults": (0, 100000), "perpage": (0, 1000), "collapsedups": (0, 1), "shortenpaths": (0, 1),
                       "reader_line_height": (140, 220), "reader_paragraph_spacing": (0, 30),
                       "reader_content_width": (480, 1040), "reader_indent": (0, 1), "reader_preserve_publisher": (0, 1)}
TEXT_PREFERENCES = {"title_link": {"download", "preview", "open", "reader"}, "defaultsort": {"relevancyrating", "mtime", "url", "filename", "fbytes", "author"},
                    "reader_theme": {"light", "sepia", "dark", "auto"}, "reader_font_family": {"serif", "sans", "system"},
                    "reader_text_align": {"left", "justify"}}


class SetupRequired(RuntimeError):
    pass


DISCORD_ACCESS_REQUIRED = "请加入 Discord 服务器，在指定频道开通文库权限后再登录。"


class ValidationError(ValueError):
    pass


class ConflictError(RuntimeError):
    def __init__(self, message, current=None):
        super().__init__(message)
        self.current = current


class NotFound(LookupError):
    pass


class AuthenticationError(RuntimeError):
    pass


class RegistrationError(RuntimeError):
    pass


class RegistrationClosed(RegistrationError):
    pass


class RegistrationThrottled(RegistrationError):
    pass


def _id():
    return uuid.uuid4().hex


def folder_name(path):
    parent = os.path.dirname(path)
    return os.path.basename(parent) or parent


def _document_summary(row):
    result = dict(row)
    result["folder_name"] = folder_name(result.pop("source_path"))
    return result


def folder_identity(library_key, path):
    return hashlib.sha256((library_key + "\0" + os.path.realpath(path)).encode()).hexdigest()


def _shelf_protects_progress(row):
    # Paths are canonical; compare the separator as well so /books-old is not
    # treated as a descendant of /books. A directory protects only its library.
    return ("EXISTS(SELECT 1 FROM bookshelf shelf "
            "JOIN document_refs saved ON saved.id=shelf.document_id "
            "JOIN document_refs document ON document.id=" + row + ".document_id "
            "WHERE shelf.user_id=" + row + ".user_id AND (saved.id=document.id OR "
            "(saved.format='folder' AND saved.library_key=document.library_key AND "
            "substr(document.source_path,1,length(rtrim(saved.source_path,'/'))+1)="
            "rtrim(saved.source_path,'/')||'/')))")


def _shelf_protects_folder(row):
    return ("EXISTS(SELECT 1 FROM bookshelf shelf "
            "JOIN document_refs saved ON saved.id=shelf.document_id "
            "WHERE shelf.user_id=" + row + ".user_id AND saved.format='folder' "
            "AND folder_identity(saved.library_key,saved.source_path)=" + row + ".folder_key)")


def _share_protects_document(row):
    # Keep chapter identities stable while a folder link exists, so cleanup
    # cannot invalidate resource URLs already loaded by an anonymous reader.
    return ("EXISTS(SELECT 1 FROM share_links share "
            "JOIN document_refs shared ON shared.id=share.document_id "
            "WHERE shared.id=" + row + ".id OR "
            "(shared.format='folder' AND shared.library_key=" + row + ".library_key AND "
            "substr(" + row + ".source_path,1,length(rtrim(shared.source_path,'/'))+1)="
            "rtrim(shared.source_path,'/')||'/'))")


def _json(value, maximum=16384):
    try:
        result = json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False)
    except (ValueError, TypeError, RecursionError) as exc:
        raise ValidationError("Invalid JSON data") from exc
    if len(result.encode("utf-8")) > maximum:
        raise ValidationError("Data exceeds size limit")
    return result


def _locator_key(identity):
    return hashlib.sha256(_json(identity).encode()).hexdigest()


def _password(value):
    if not isinstance(value, str) or not 8 <= len(value) <= 128:
        raise ValidationError("密码需为 8–128 个字符。")
    kinds = (any(c.isalpha() for c in value),
             any(c.isdecimal() for c in value),
             any(unicodedata.category(c)[0] in "PS" for c in value))
    if sum(kinds) < 2:
        raise ValidationError("密码至少需包含字母、数字、符号中的两类。")
    return value


def _username(value):
    if not isinstance(value, str) or not USERNAME.fullmatch(value):
        raise ValidationError("Username must contain 3–32 ASCII letters, digits, dots, underscores or hyphens")
    return value.lower()


def _integer(value, minimum=0, maximum=2**53):
    if isinstance(value, bool) or not isinstance(value, int) or not minimum <= value <= maximum:
        raise ValidationError("Invalid integer")
    return value


def _safe_wal_version():
    # Upstream WAL-reset fixes. Unknown vendor backports conservatively use DELETE.
    version = sqlite3.sqlite_version_info
    return version >= (3, 51, 3) or ((3, 50, 7) <= version < (3, 51, 0)) or ((3, 44, 6) <= version < (3, 45, 0))


SCHEMA = """
CREATE TABLE schema_migrations(version INTEGER PRIMARY KEY, applied_at REAL NOT NULL);
CREATE TABLE users(id TEXT PRIMARY KEY, username_normalized TEXT UNIQUE NOT NULL, display_name TEXT NOT NULL, password_hash TEXT NOT NULL, role TEXT NOT NULL CHECK(role IN ('admin','member')), status TEXT NOT NULL CHECK(status IN ('active','disabled')), must_change_password INTEGER NOT NULL, auth_version INTEGER NOT NULL DEFAULT 1, created_at REAL NOT NULL, updated_at REAL NOT NULL);
CREATE TABLE sessions(id TEXT PRIMARY KEY, token_hash TEXT UNIQUE NOT NULL, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE, auth_version INTEGER NOT NULL, created_at REAL NOT NULL, last_seen_at REAL NOT NULL, idle_expires_at REAL NOT NULL, absolute_expires_at REAL NOT NULL, revoked_at REAL, device_label TEXT NOT NULL);
CREATE INDEX sessions_user ON sessions(user_id,absolute_expires_at);
CREATE TABLE user_settings(user_id TEXT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE, preferences_json TEXT NOT NULL DEFAULT '{}', schema_version INTEGER NOT NULL DEFAULT 1, search_history_enabled INTEGER NOT NULL DEFAULT 1, reading_history_enabled INTEGER NOT NULL DEFAULT 1, progress_sync_enabled INTEGER NOT NULL DEFAULT 1, search_epoch INTEGER NOT NULL DEFAULT 1, reading_epoch INTEGER NOT NULL DEFAULT 1, progress_epoch INTEGER NOT NULL DEFAULT 1, updated_at REAL NOT NULL);
CREATE TABLE document_refs(id TEXT PRIMARY KEY, library_key TEXT NOT NULL, locator_key TEXT NOT NULL, source_url TEXT NOT NULL, source_path TEXT NOT NULL, ipath TEXT NOT NULL, rcludi TEXT NOT NULL, title TEXT NOT NULL, format TEXT NOT NULL, content_version TEXT NOT NULL, last_verified_at REAL NOT NULL, UNIQUE(library_key,locator_key));
CREATE TABLE search_history(id TEXT PRIMARY KEY, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE, query_json TEXT NOT NULL, query_fingerprint TEXT NOT NULL, settings_snapshot TEXT NOT NULL, scope_version TEXT NOT NULL, status TEXT NOT NULL CHECK(status IN ('pending','success','failed')), history_epoch INTEGER NOT NULL, created_at REAL NOT NULL, completed_at REAL, result_count INTEGER);
CREATE INDEX search_user ON search_history(user_id,status,completed_at DESC,id DESC);
CREATE TABLE reading_history(id TEXT PRIMARY KEY, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE, document_id TEXT NOT NULL REFERENCES document_refs(id), title_snapshot TEXT NOT NULL, first_opened_at REAL NOT NULL, last_opened_at REAL NOT NULL, UNIQUE(user_id,document_id));
CREATE INDEX reading_user ON reading_history(user_id,last_opened_at DESC,id DESC);
CREATE TABLE reading_progress(user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE, document_id TEXT NOT NULL REFERENCES document_refs(id), position_json TEXT NOT NULL, position_version INTEGER NOT NULL DEFAULT 1, content_version TEXT NOT NULL, revision INTEGER NOT NULL DEFAULT 0, writer_id TEXT NOT NULL DEFAULT '', writer_seq INTEGER NOT NULL DEFAULT 0, progress REAL, origin TEXT NOT NULL DEFAULT 'reading', imported_at REAL, updated_at REAL NOT NULL, PRIMARY KEY(user_id,document_id));
CREATE TABLE folder_resume(user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE, folder_key TEXT NOT NULL, last_document_id TEXT NOT NULL REFERENCES document_refs(id), revision INTEGER NOT NULL DEFAULT 1, updated_at REAL NOT NULL, PRIMARY KEY(user_id,folder_key));
CREATE TABLE bookshelf(user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE, document_id TEXT NOT NULL REFERENCES document_refs(id), added_at REAL NOT NULL, updated_at REAL NOT NULL, PRIMARY KEY(user_id,document_id));
CREATE TABLE login_throttle(bucket_key TEXT PRIMARY KEY, window_start REAL NOT NULL, failure_count INTEGER NOT NULL DEFAULT 0, blocked_until REAL NOT NULL DEFAULT 0, expires_at REAL NOT NULL);
"""


# This additive extension keeps existing version-1 databases usable. Creation is
# serialized by SQLite before the first share operation; it never rebuilds or
# modifies the existing account tables.
SHARE_SCHEMA = (
    "CREATE TABLE IF NOT EXISTS share_links(id TEXT PRIMARY KEY, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE, document_id TEXT NOT NULL REFERENCES document_refs(id), token TEXT UNIQUE NOT NULL, created_at REAL NOT NULL, expires_at REAL NOT NULL, updated_at REAL NOT NULL)",
    "CREATE INDEX IF NOT EXISTS shares_user ON share_links(user_id,created_at DESC,id DESC)",
)

RECOMMENDATION_SCHEMA = (
    "CREATE TABLE IF NOT EXISTS random_batches(user_id TEXT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE, day TEXT NOT NULL, batch INTEGER NOT NULL)",
    "CREATE TABLE IF NOT EXISTS search_recommendations(user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE, document_id TEXT NOT NULL REFERENCES document_refs(id), source_query TEXT NOT NULL, updated_at REAL NOT NULL, PRIMARY KEY(user_id,document_id))",
    "CREATE INDEX IF NOT EXISTS recommendations_user ON search_recommendations(user_id,updated_at DESC)",
)

LOGIN_HISTORY_SCHEMA = (
    "CREATE TABLE IF NOT EXISTS login_history(id TEXT PRIMARY KEY, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE, created_at REAL NOT NULL, address TEXT NOT NULL, device_label TEXT NOT NULL)",
    "CREATE INDEX IF NOT EXISTS login_history_user ON login_history(user_id,created_at DESC,id DESC)",
    "CREATE INDEX IF NOT EXISTS users_created ON users(created_at DESC,id DESC)",
)

ACTIVATION_SCHEMA = """
CREATE TABLE IF NOT EXISTS activation_codes(
    id TEXT PRIMARY KEY, code_key BLOB NOT NULL UNIQUE, encrypted_code BLOB NOT NULL,
    max_accounts INTEGER NOT NULL CHECK(max_accounts>=0), used_count INTEGER NOT NULL DEFAULT 0
)
"""
CODE_AVAILABLE = "(max_accounts=0 OR used_count<max_accounts)"


LEADERBOARD_SCHEMA = (
    "CREATE TABLE IF NOT EXISTS reading_opens(id TEXT PRIMARY KEY, document_id TEXT NOT NULL REFERENCES document_refs(id), opened_at REAL NOT NULL)",
    """CREATE TABLE IF NOT EXISTS latest_reader_days(
        library_key TEXT NOT NULL, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        day_start INTEGER NOT NULL, PRIMARY KEY(library_key,user_id))""",
    "CREATE INDEX IF NOT EXISTS reading_opens_document ON reading_opens(document_id,opened_at)",
    """CREATE TABLE IF NOT EXISTS bookshelf_additions(
        document_id TEXT NOT NULL REFERENCES document_refs(id), day_start INTEGER NOT NULL,
        additions INTEGER NOT NULL, PRIMARY KEY(document_id,day_start))""",
)


def _reading_day_start(timestamp):
    # 04:00 UTC+8 is 20:00 UTC on the preceding date.
    now = int(timestamp)
    return now - (now - 20 * 3600) % DAY


class Store:
    def __init__(self, path=None):
        raw = path or os.environ.get("RECOLL_WEBUI_DB_PATH") or "~/.local/share/recoll-webui/app.sqlite3"
        self.path = os.path.abspath(os.path.expanduser(os.fspath(raw)))
        self.secret_path = self.path + ".secret"
        self.registration_path = self.path + ".registration.json"
        self._discord_ready = False
        self._shares_initialized = False
        self._recommendations_initialized = False
        self._login_history_initialized = False
        self._activation_codes_initialized = False
        self._leaderboards_initialized = False

    @contextlib.contextmanager
    def _connection(self, write=False):
        if not os.path.isfile(self.path):
            raise SetupRequired("Initialize the application database before starting workers")
        connection = sqlite3.connect(Path(self.path).as_uri() + "?mode=rw", uri=True, timeout=3, isolation_level=None)
        connection.row_factory = sqlite3.Row
        connection.create_function("folder_identity", 2, folder_identity, deterministic=True)
        try:
            connection.execute("PRAGMA foreign_keys=ON")
            connection.execute("PRAGMA busy_timeout=3000")
            try:
                row = connection.execute("SELECT MAX(version) FROM schema_migrations").fetchone()
            except sqlite3.DatabaseError as exc:
                raise SetupRequired("Database schema is not initialized") from exc
            if not row or row[0] != SCHEMA_VERSION:
                raise SetupRequired("Database schema does not match this application version")
            if write:
                connection.execute("BEGIN IMMEDIATE")
            yield connection
            if write:
                connection.commit()
        except BaseException:
            if write:
                connection.rollback()
            raise
        finally:
            connection.close()

    @contextlib.contextmanager
    def _maintenance_lock(self):
        parent = os.path.dirname(self.path)
        os.makedirs(parent, mode=0o700, exist_ok=True)
        descriptor = os.open(self.path + ".lock", os.O_RDWR | os.O_CREAT, 0o600)
        try:
            os.fchmod(descriptor, 0o600)
            fcntl.flock(descriptor, fcntl.LOCK_EX)
            yield
        finally:
            os.close(descriptor)

    def initialized(self):
        try:
            with self._connection():
                return True
        except (SetupRequired, sqlite3.DatabaseError):
            return False

    def initialize(self):
        with self._maintenance_lock():
            if os.path.exists(self.path) and os.path.getsize(self.path):
                if not self.initialized():
                    raise SetupRequired("Existing database has an unsupported schema; explicit migration is required")
            else:
                descriptor = os.open(self.path, os.O_RDWR | os.O_CREAT, 0o600)
                os.close(descriptor)
                connection = sqlite3.connect(self.path)
                try:
                    connection.execute("PRAGMA journal_mode=" + ("WAL" if _safe_wal_version() else "DELETE"))
                    connection.executescript("BEGIN IMMEDIATE;" + SCHEMA + "INSERT INTO schema_migrations VALUES (1, strftime('%s','now'));COMMIT;")
                    with connection:
                        for statement in SHARE_SCHEMA + RECOMMENDATION_SCHEMA + LEADERBOARD_SCHEMA:
                            connection.execute(statement)
                finally:
                    connection.close()
            if not os.path.exists(self.secret_path):
                descriptor = os.open(self.secret_path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(descriptor, "wb") as stream:
                    stream.write(secrets.token_bytes(64))
                    stream.flush()
                    os.fsync(stream.fileno())
            os.chmod(self.path, 0o600)
            os.chmod(self.secret_path, 0o600)
        return {"schema_version": SCHEMA_VERSION, "sqlite_version": sqlite3.sqlite_version, "journal_mode": "wal" if _safe_wal_version() else "delete"}

    def secret(self):
        try:
            with open(self.secret_path, "rb") as stream:
                value = stream.read()
        except OSError as exc:
            raise SetupRequired("Persistent signing secret is unavailable; run the local initialization command") from exc
        if len(value) != 64:
            raise SetupRequired("Persistent signing secret is invalid")
        return value

    @staticmethod
    def _user(row):
        result = {key: row[key] for key in ("id", "display_name", "role", "status", "must_change_password", "auth_version", "created_at", "updated_at")}
        result["username"] = row["username_normalized"]
        result["must_change_password"] = bool(result["must_change_password"])
        return result

    @staticmethod
    def _require_user(connection, user_id):
        row = connection.execute("SELECT * FROM users WHERE id=? AND status='active'", (user_id,)).fetchone()
        if not row:
            raise NotFound("Account not found")
        return row

    def create_user(self, username, password, display_name="", role="member", must_change_password=True):
        username = _username(username)
        if role not in ("admin", "member") or not isinstance(display_name, str) or len(display_name) > 100:
            raise ValidationError("Invalid role or display name")
        password_hash = PASSWORDS.hash(_password(password))
        identifier, now = _id(), time.time()
        try:
            with self._connection(write=True) as connection:
                connection.execute("INSERT INTO users VALUES (?,?,?,?,?,'active',?,1,?,?)", (identifier, username, display_name, password_hash, role, int(bool(must_change_password)), now, now))
                connection.execute("INSERT INTO user_settings(user_id,updated_at) VALUES (?,?)", (identifier, now))
                row = connection.execute("SELECT * FROM users WHERE id=?", (identifier,)).fetchone()
        except sqlite3.IntegrityError as exc:
            raise ConflictError("Username is already in use") from exc
        return self._user(row)

    def _registration_config(self):
        try:
            with open(self.registration_path, encoding="utf-8") as stream:
                raw = stream.read(8193)
        except FileNotFoundError:
            return {"enabled": False, "activation_required": True, "activation_code_hash": ""}
        except UnicodeError as exc:
            raise SetupRequired("Registration configuration is invalid") from exc
        try:
            config = json.loads(raw)
            if (len(raw) > 8192 or not isinstance(config, dict)
                    or type(config.get("enabled")) is not bool
                    or type(config.get("activation_required")) is not bool
                    or not isinstance(config.get("activation_code_hash"), str)
                    or len(config["activation_code_hash"]) > 1024):
                raise ValueError()
        except (ValueError, TypeError, RecursionError) as exc:
            raise SetupRequired("Registration configuration is invalid") from exc
        return {key: config[key] for key in ("enabled", "activation_required", "activation_code_hash")}

    def _ensure_activation_codes(self):
        if not self._activation_codes_initialized:
            with self._connection(write=True) as connection:
                connection.execute(ACTIVATION_SCHEMA)
            self._activation_codes_initialized = True

    @staticmethod
    def _registration_public(config, connection):
        has_code = bool(config["activation_code_hash"]) or bool(connection.execute(
            "SELECT 1 FROM activation_codes WHERE " + CODE_AVAILABLE + " LIMIT 1").fetchone())
        return {"enabled": config["enabled"], "activation_required": config["activation_required"],
                "activation_code_set": has_code}

    def registration_settings(self):
        # Atomic replacement lets readers observe a whole old or new configuration.
        # A missing private sidecar always closes public registration.
        self._ensure_activation_codes()
        with self._connection() as connection:
            return self._registration_public(self._registration_config(), connection)

    @contextlib.contextmanager
    def _registration_lock(self):
        descriptor = os.open(self.path + ".registration.lock", os.O_RDWR | os.O_CREAT, 0o600)
        try:
            os.fchmod(descriptor, 0o600)
            fcntl.flock(descriptor, fcntl.LOCK_EX)
            yield
        finally:
            os.close(descriptor)

    def _save_registration_config(self, config):
        temporary = self.registration_path + "." + secrets.token_hex(12) + ".tmp"
        try:
            descriptor = os.open(temporary, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
            with os.fdopen(descriptor, "w", encoding="utf-8") as stream:
                os.fchmod(stream.fileno(), 0o600)
                stream.write(_json(config))
                stream.write("\n")
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(temporary, self.registration_path)
            descriptor = os.open(os.path.dirname(self.registration_path), os.O_RDONLY)
            try:
                os.fsync(descriptor)
            finally:
                os.close(descriptor)
        finally:
            with contextlib.suppress(FileNotFoundError):
                os.unlink(temporary)

    @staticmethod
    def _require_registration_admin(connection, actor_id):
        actor = connection.execute("SELECT role FROM users WHERE id=? AND status='active'", (actor_id,)).fetchone()
        if not actor or actor["role"] != "admin":
            raise AuthenticationError("Administrator access required")

    def _code_cipher(self):
        key = hmac.digest(self.secret(), b"activation-code-encryption", "sha256")
        return Fernet(base64.urlsafe_b64encode(key))

    def _code_key(self, code):
        return hmac.digest(self.secret(), b"activation-code-lookup:" + code.encode(), "sha256")

    @staticmethod
    def _legacy_code_id(config):
        # A stale form must not deactivate a replacement code.
        encoded = config["activation_code_hash"]
        return hashlib.sha256(encoded.encode()).hexdigest() if encoded else None

    @staticmethod
    def _matches_legacy_code(config, code):
        encoded = config["activation_code_hash"]
        try:
            return bool(encoded) and PASSWORDS.verify(encoded, code)
        except (VerifyMismatchError, VerificationError, InvalidHashError):
            return False

    def list_activation_codes(self, actor_id):
        self._ensure_activation_codes()
        with self._connection() as connection:
            self._require_registration_admin(connection, actor_id)
            rows = connection.execute(
                "SELECT id,encrypted_code,max_accounts,used_count FROM activation_codes WHERE "
                + CODE_AVAILABLE + " ORDER BY rowid DESC").fetchall()
        cipher = self._code_cipher()
        try:
            codes = [dict(id=row["id"], code=cipher.decrypt(row["encrypted_code"]).decode(),
                          max_accounts=row["max_accounts"], used_count=row["used_count"]) for row in rows]
        except InvalidToken as exc:
            raise SetupRequired("Activation codes cannot be decrypted with this signing secret") from exc
        legacy = self._legacy_code_id(self._registration_config())
        if legacy:
            codes.append(dict(id=legacy, code=None, max_accounts=0, used_count=None))
        return codes

    def add_activation_code(self, actor_id, code, max_accounts=0):
        if not isinstance(code, str) or not code.strip() or len(code) > 128:
            raise ValidationError("激活码不能为空，长度不能超过 128 个字符。")
        _integer(max_accounts)
        self._ensure_activation_codes()
        with self._registration_lock():
            matches_legacy = self._matches_legacy_code(self._registration_config(), code)
            with self._connection(write=True) as connection:
                self._require_registration_admin(connection, actor_id)
                if matches_legacy:
                    raise ConflictError("该激活码已存在。")
                result = connection.execute(
                    "INSERT INTO activation_codes(id,code_key,encrypted_code,max_accounts) VALUES(?,?,?,?) "
                    "ON CONFLICT(code_key) DO NOTHING",
                    (_id(), self._code_key(code), self._code_cipher().encrypt(code.encode()), max_accounts))
                if not result.rowcount:
                    raise ConflictError("该激活码已存在或已用完，请换一个激活码。")

    def disable_activation_code(self, actor_id, code_id):
        self._ensure_activation_codes()
        with self._registration_lock(), self._connection(write=True) as connection:
            self._require_registration_admin(connection, actor_id)
            config = self._registration_config()
            if code_id and code_id == self._legacy_code_id(config):
                config["activation_code_hash"] = ""
                self._save_registration_config(config)
            elif not connection.execute("DELETE FROM activation_codes WHERE id=?", (code_id,)).rowcount:
                raise NotFound("Activation code not found")

    def configure_registration(self, actor_id, enabled, activation_required, activation_code=""):
        if type(enabled) is not bool or type(activation_required) is not bool:
            raise ValidationError("Registration switches must be booleans")
        if not isinstance(activation_code, str) or len(activation_code) > 128:
            raise ValidationError("Activation code must contain at most 128 characters")
        with self._connection() as connection:
            self._require_registration_admin(connection, actor_id)
        # Hashing does not keep a database transaction or the configuration lock open.
        encoded = PASSWORDS.hash(activation_code) if activation_code else None
        self._ensure_activation_codes()
        with self._registration_lock():
            with self._connection(write=True) as connection:
                self._require_registration_admin(connection, actor_id)
                config = self._registration_config()
                if encoded is not None:
                    if connection.execute("SELECT 1 FROM activation_codes WHERE code_key=?",
                                          (self._code_key(activation_code),)).fetchone():
                        raise ConflictError("该激活码已存在或已用完，请换一个激活码。")
                    config["activation_code_hash"] = encoded
                config.update(enabled=enabled, activation_required=activation_required)
                settings = self._registration_public(config, connection)
                if enabled and activation_required and not settings["activation_code_set"]:
                    raise ValidationError("Set an activation code before requiring it for registration")
                self._save_registration_config(config)
        return settings

    def _registration_attempt(self, address):
        # Separate namespace: successful registrations also consume the address budget.
        key = "register:" + hashlib.sha256(str(address or "unknown").encode()).hexdigest()
        now = time.time()
        with self._connection(write=True) as connection:
            current = connection.execute("SELECT * FROM login_throttle WHERE bucket_key=?", (key,)).fetchone()
            if current and current["expires_at"] > now and current["blocked_until"] > now:
                raise RegistrationThrottled("Too many registration attempts; try again later")
            in_window = current and current["window_start"] > now - 900 and current["expires_at"] > now
            count = current["failure_count"] + 1 if in_window else 1
            start = current["window_start"] if in_window else now
            delay = min(300, 2 ** min(count - 5, 9)) if count >= 5 else 0
            connection.execute("INSERT OR REPLACE INTO login_throttle VALUES(?,?,?,?,?)",
                               (key, start, count, now + delay, now + 900))

    def _verify_registration_code(self, config, activation_code):
        if not config["enabled"]:
            raise RegistrationClosed("Registration is closed")
        if not config["activation_required"]:
            return None
        self._ensure_activation_codes()
        with self._connection() as connection:
            row = connection.execute("SELECT id FROM activation_codes WHERE code_key=? AND " + CODE_AVAILABLE,
                                     (self._code_key(activation_code),)).fetchone()
        if row:
            return row["id"]
        if self._matches_legacy_code(config, activation_code):
            return self._legacy_code_id(config)
        raise RegistrationError("Activation code is invalid")

    def register_user(self, username, password, activation_code="", address=""):
        self._registration_attempt(address)
        username = _username(username)
        password = _password(password)
        if not isinstance(activation_code, str) or len(activation_code) > 128:
            raise ValidationError("Activation code must contain at most 128 characters")
        code_id = self._verify_registration_code(self._registration_config(), activation_code)
        password_hash = PASSWORDS.hash(password)
        identifier, now = _id(), time.time()
        with self._registration_lock():
            config = self._registration_config()
            if not config["enabled"]:
                raise RegistrationClosed("Registration is closed")
            try:
                with self._connection(write=True) as connection:
                    # A code can be disabled or reach its limit while the password is hashed.
                    # Claim its slot in the same transaction as the account and settings.
                    if config["activation_required"]:
                        if not code_id:
                            raise RegistrationError("Activation code is invalid")
                        if code_id != self._legacy_code_id(config):
                            claimed = connection.execute(
                                "UPDATE activation_codes SET used_count=used_count+1 WHERE id=? AND " + CODE_AVAILABLE,
                                (code_id,))
                            if not claimed.rowcount:
                                raise RegistrationError("Activation code is invalid")
                    connection.execute("INSERT INTO users VALUES (?,?,?,?,'member','active',0,1,?,?)",
                                       (identifier, username, "", password_hash, now, now))
                    connection.execute("INSERT INTO user_settings(user_id,updated_at) VALUES (?,?)", (identifier, now))
                    row = connection.execute("SELECT * FROM users WHERE id=?", (identifier,)).fetchone()
            except sqlite3.IntegrityError as exc:
                raise ConflictError("Username is already in use") from exc
        return self._user(row)

    def list_users(self):
        with self._connection() as connection:
            return [self._user(row) for row in connection.execute("SELECT * FROM users ORDER BY username_normalized")]

    def get_user(self, user_id):
        with self._connection() as connection:
            row = connection.execute("SELECT * FROM users WHERE id=?", (user_id,)).fetchone()
            if not row:
                raise NotFound("Account not found")
            return self._user(row)

    def user_page(self, page=1):
        self._ensure_login_history()
        size = 10
        with self._connection() as connection:
            connection.execute("BEGIN")
            total = connection.execute("SELECT COUNT(*) FROM users").fetchone()[0]
            pages = max(1, (total + size - 1) // size)
            page = min(max(page, 1), pages)
            rows = connection.execute("""
                SELECT u.*, (SELECT MAX(created_at) FROM login_history
                             WHERE user_id=u.id AND created_at>?) AS last_login_at
                FROM users u ORDER BY u.created_at DESC,u.id DESC LIMIT ? OFFSET ?
            """, (time.time() - 180 * DAY, size, (page - 1) * size))
            items = [dict(self._user(row), last_login_at=row["last_login_at"]) for row in rows]
        return dict(items=items, page=page, pages=pages, total=total)

    def update_user(self, actor_id, target_id, action, **values):
        action = {"set-role": "role", "reset_password": "reset-password", "set_role": "role"}.get(action, action)
        if action == "delete":
            self._ensure_leaderboards()  # Backfill before the account's shelf is removed.
        if action not in {"role", "enable", "disable", "delete", "reset-password", "update"}:
            raise ValidationError("Unknown account action")
        password_hash = PASSWORDS.hash(_password(values.get("password", values.get("new_password")))) if action == "reset-password" else None
        with self._connection(write=True) as connection:
            if actor_id is not None:
                actor = self._require_user(connection, actor_id)
                if actor["role"] != "admin":
                    raise AuthenticationError("Administrator access required")
            target = connection.execute("SELECT * FROM users WHERE id=?", (target_id,)).fetchone()
            if not target:
                raise NotFound("Account not found")
            role = values.get("role", target["role"])
            if role not in {"admin", "member"}:
                raise ValidationError("Invalid role")
            status = "disabled" if action == "disable" else "active" if action == "enable" else target["status"]
            removing_admin = target["role"] == "admin" and target["status"] == "active" and (action == "delete" or status != "active" or (action in {"role", "update"} and role != "admin"))
            if removing_admin and connection.execute("SELECT COUNT(*) FROM users WHERE role='admin' AND status='active'").fetchone()[0] <= 1:
                raise ConflictError("The last active administrator cannot be removed, disabled or demoted")
            if action == "delete":
                connection.execute("DELETE FROM users WHERE id=?", (target_id,))
                return None
            fields = {"updated_at": time.time()}
            revoke = False
            if action in {"role", "update"} and role != target["role"]:
                fields["role"], revoke = role, True
            if action in {"enable", "disable"}:
                fields["status"], revoke = status, True
            if action == "reset-password":
                if target["password_hash"] == "!discord":
                    raise ValidationError("Discord 账号不支持密码登录。")
                fields.update(password_hash=password_hash, must_change_password=1)
                revoke = True
            if "display_name" in values:
                name = values["display_name"]
                if not isinstance(name, str) or len(name) > 100:
                    raise ValidationError("Invalid display name")
                fields["display_name"] = name
            if revoke:
                fields["auth_version"] = target["auth_version"] + 1
                connection.execute("DELETE FROM sessions WHERE user_id=?", (target_id,))
            connection.execute("UPDATE users SET " + ",".join(key + "=?" for key in fields) + " WHERE id=?", tuple(fields.values()) + (target_id,))
            return self._user(connection.execute("SELECT * FROM users WHERE id=?", (target_id,)).fetchone())

    def _settings(self, connection, user_id):
        row = connection.execute("SELECT * FROM user_settings WHERE user_id=?", (user_id,)).fetchone()
        if not row:
            raise NotFound("Account settings not found")
        preferences = json.loads(row["preferences_json"])
        preferences.pop("font_size", None)
        return dict(preferences=preferences, **{key: bool(row[key]) for key in FLAGS}, **{key: row[key] for key in EPOCHS})

    def get_settings(self, user_id):
        with self._connection() as connection:
            self._require_user(connection, user_id)
            return self._settings(connection, user_id)

    @staticmethod
    def _preferences(preferences):
        if not isinstance(preferences, dict):
            raise ValidationError("Preferences must be an object")
        clean = {}
        for key, value in preferences.items():
            if key in INTEGER_PREFERENCES:
                clean[key] = _integer(value, *INTEGER_PREFERENCES[key])
            elif key in TEXT_PREFERENCES and isinstance(value, str) and value in TEXT_PREFERENCES[key]:
                clean[key] = value
            elif key == "timefmt" and isinstance(value, str) and len(value) <= 100:
                clean[key] = value
            elif key == "csvfields" and isinstance(value, str) and len(value) <= 1000 and all(re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", field) for field in value.split()):
                clean[key] = value
            else:
                raise ValidationError("Unsupported preference: " + str(key))
        _json(clean)
        return clean

    def save_settings(self, user_id, preferences=None, flags=None):
        clean = self._preferences(preferences) if preferences is not None else None
        if flags is not None and (not isinstance(flags, dict) or any(key not in FLAGS or not isinstance(value, bool) for key, value in flags.items())):
            raise ValidationError("Invalid recording switches")
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            current = self._settings(connection, user_id)
            merged = current["preferences"]
            if clean is not None:
                merged.update(clean)
            fields = {"preferences_json": _json(merged), "updated_at": time.time()}
            for flag, value in (flags or {}).items():
                fields[flag] = int(bool(value))
                if bool(value) != current[flag]:
                    epoch = EPOCHS[FLAGS.index(flag)]
                    fields[epoch] = current[epoch] + 1
            connection.execute("UPDATE user_settings SET " + ",".join(key + "=?" for key in fields) + " WHERE user_id=?", tuple(fields.values()) + (user_id,))
            return self._settings(connection, user_id)

    @staticmethod
    def _buckets(username, address):
        return [hashlib.sha256((kind + ":" + str(value)).encode()).hexdigest() for kind, value in (("user", username), ("address", address or "unknown"))]

    def authenticate(self, username, password, address="", device_label="", remember=False):
        self._ensure_login_history()
        normalized = str(username).lower()[:256]
        keys, now = self._buckets(normalized, address), time.time()
        with self._connection() as connection:
            for key in keys:
                throttle = connection.execute("SELECT blocked_until FROM login_throttle WHERE bucket_key=? AND expires_at>?", (key, now)).fetchone()
                if throttle and throttle[0] > now:
                    raise AuthenticationError("Invalid credentials or too many attempts; try again later")
            row = connection.execute("SELECT * FROM users WHERE username_normalized=?", (normalized,)).fetchone()
        # Always perform one expensive verification, including nonexistent users.
        encoded = row["password_hash"] if row else "$argon2id$v=19$m=19456,t=2,p=1$c29tZXNhbHRmb3JkdW1teQ$aoNvJ1xQgwj7wGoA7N6TWc3bwpPlvH7ko0dMPnSwcRA"
        try:
            valid = isinstance(password, str) and len(password) <= 128 and PASSWORDS.verify(encoded, password)
        except (VerifyMismatchError, VerificationError, InvalidHashError):
            valid = False
        valid = valid and row is not None and row["status"] == "active"
        new_hash = PASSWORDS.hash(password) if valid and PASSWORDS.check_needs_rehash(encoded) else None
        token, session_id = secrets.token_urlsafe(48), _id()
        with self._connection(write=True) as connection:
            if valid:
                fresh = connection.execute("SELECT * FROM users WHERE id=? AND status='active' AND auth_version=? AND password_hash=?", (row["id"], row["auth_version"], encoded)).fetchone()
                valid = fresh is not None
            if not valid:
                for key in keys:
                    current = connection.execute("SELECT * FROM login_throttle WHERE bucket_key=?", (key,)).fetchone()
                    count = current["failure_count"] + 1 if current and current["window_start"] > now - 900 else 1
                    start = current["window_start"] if current and current["window_start"] > now - 900 else now
                    delay = min(300, 2 ** min(count - 5, 9)) if count >= 5 else 0
                    connection.execute("INSERT OR REPLACE INTO login_throttle VALUES(?,?,?,?,?)", (key, start, count, now + delay, now + 900))
            else:
                connection.execute("DELETE FROM login_throttle WHERE bucket_key=?", (keys[0],))
                if new_hash:
                    connection.execute("UPDATE users SET password_hash=? WHERE id=?", (new_hash, row["id"]))
                self._issue_session(connection, row, now, token, session_id, address, device_label)
        if not valid:
            raise AuthenticationError("Invalid credentials or too many attempts; try again later")
        return token, self.get_session(token)

    def _issue_session(self, connection, row, now, token, session_id, address, device_label):
        connection.execute("INSERT INTO sessions VALUES(?,?,?,?,?,?,?,?,NULL,?)", (session_id, hashlib.sha256(token.encode()).hexdigest(), row["id"], row["auth_version"], now, now, now + 7 * DAY, now + 30 * DAY, str(device_label)[:200]))
        connection.execute("INSERT INTO login_history VALUES(?,?,?,?,?)", (_id(), row["id"], now, str(address or '')[:100], str(device_label or '')[:200]))
        self._cap(connection, "login_history", row["id"], "created_at", 500)
        connection.execute("DELETE FROM sessions WHERE user_id=? AND id NOT IN (SELECT id FROM sessions WHERE user_id=? ORDER BY created_at DESC LIMIT 20)", (row["id"], row["id"]))

    def ensure_discord(self):
        if self._discord_ready:
            return
        with self._connection(write=True) as db:
            db.execute("""CREATE TABLE IF NOT EXISTS discord_access(
                discord_id TEXT PRIMARY KEY, guild TEXT NOT NULL, channel TEXT NOT NULL,
                joined TEXT NOT NULL, verified REAL NOT NULL, interaction INTEGER NOT NULL,
                user_id TEXT UNIQUE REFERENCES users(id) ON DELETE CASCADE, local INTEGER DEFAULT 0)""")
            db.execute("""CREATE TABLE IF NOT EXISTS discord_sessions(
                session_id TEXT PRIMARY KEY REFERENCES sessions(id) ON DELETE CASCADE,
                discord_id TEXT NOT NULL, checked REAL NOT NULL)""")

            db.execute("""CREATE TABLE IF NOT EXISTS discord_codes(
                digest TEXT PRIMARY KEY, session_id TEXT REFERENCES sessions(id) ON DELETE CASCADE,
                expires REAL NOT NULL)""")
            db.execute("""CREATE TABLE IF NOT EXISTS discord_consent(
                discord_id TEXT PRIMARY KEY, guild TEXT NOT NULL, notice TEXT NOT NULL,
                joined TEXT NOT NULL, accepted REAL NOT NULL, action INTEGER NOT NULL,
                ticket TEXT UNIQUE, expires REAL, home TEXT REFERENCES users(id) ON DELETE SET NULL)""")
        self._discord_ready = True

    def agree_discord(self, uid, guild, notice, joined, action):
        with self._connection(write=True) as db:
            db.execute("""INSERT INTO discord_consent(discord_id,guild,notice,joined,accepted,action)
                VALUES(?,?,?,?,?,?) ON CONFLICT(discord_id) DO UPDATE SET
                guild=excluded.guild,notice=excluded.notice,joined=excluded.joined,
                accepted=excluded.accepted,action=excluded.action,ticket=NULL
                WHERE excluded.action>discord_consent.action""",
                (uid, guild, notice, joined, time.time(), int(action)))

    def discord_command(self, uid, guild, notice, joined, action, binding):
        ticket = secrets.token_urlsafe(32) if binding else None
        with self._connection(write=True) as db:
            changed = db.execute("""UPDATE discord_consent SET action=?,ticket=?,expires=?
                WHERE discord_id=? AND guild=? AND notice=? AND joined=? AND action<?""",
                (int(action), hashlib.sha256(ticket.encode()).hexdigest() if ticket else None,
                 time.time()+600, uid, guild, notice, joined, int(action)))
            return (ticket or True) if changed.rowcount else None

    @staticmethod
    def _detach_discord(db, uid):
        db.execute("UPDATE discord_consent SET ticket=NULL WHERE discord_id=?", (uid,))
        db.execute("DELETE FROM sessions WHERE id IN (SELECT session_id FROM discord_sessions WHERE discord_id=?)", (uid,))
        db.execute("""UPDATE discord_access SET local=0,
            user_id=(SELECT home FROM discord_consent WHERE discord_id=?) WHERE discord_id=?""", (uid, uid))

    def discord_binding(self, ticket, session_id):
        with self._connection() as db:
            if db.execute("SELECT 1 FROM discord_sessions WHERE session_id=?", (session_id,)).fetchone():
                raise ValidationError("请退出 Discord 登录，用目标文库账号的用户名和密码登录后再绑定。")
            row = db.execute("SELECT discord_id FROM discord_consent WHERE ticket=? AND expires>?",
                             (hashlib.sha256(ticket.encode()).hexdigest(), time.time())).fetchone()
            if not row:
                raise ValidationError("链接已失效，请回到闲聊频道重新使用 /bind。")
            return row[0]

    def verify_discord(self, uid, guild, channel, joined, interaction):
        with self._connection(write=True) as db:
            db.execute("""INSERT INTO discord_access(discord_id,guild,channel,joined,verified,interaction)
                VALUES(?,?,?,?,?,?) ON CONFLICT(discord_id) DO UPDATE SET
                guild=excluded.guild, channel=excluded.channel, joined=excluded.joined,
                verified=excluded.verified, interaction=excluded.interaction
                WHERE excluded.interaction > discord_access.interaction""",
                (uid, guild, channel, joined, time.time(), int(interaction)))

    def discord_link(self, user_id):
        with self._connection() as db:
            return db.execute("SELECT * FROM discord_access WHERE user_id=?", (user_id,)).fetchone()

    def unlink_discord(self, user_id):
        with self._connection(write=True) as db:
            link = db.execute("SELECT discord_id FROM discord_access WHERE user_id=? AND local=1", (user_id,)).fetchone()
            if link:
                self._detach_discord(db, link[0])

    def _bind_discord(self, db, uid, guild, channel, joined, bind, ticket, notice, session_id):
        now = time.time()
        consent = db.execute("""SELECT action FROM discord_consent WHERE discord_id=? AND guild=?
            AND joined=? AND notice=? AND ticket=? AND expires>?""",
            (uid, guild, joined, notice, hashlib.sha256(ticket.encode()).hexdigest(), now)).fetchone()
        if not consent:
            raise ValidationError("链接过期或 Discord 身份不符，请使用发起 /bind 的账号。")
        if not db.execute("""SELECT 1 FROM sessions s JOIN users u ON u.id=s.user_id
                WHERE s.id=? AND s.user_id=? AND s.revoked_at IS NULL AND s.auth_version=u.auth_version
                AND s.absolute_expires_at>? AND s.idle_expires_at>? AND u.status='active'
                AND u.password_hash!='!discord' AND NOT EXISTS
                (SELECT 1 FROM discord_sessions WHERE session_id=s.id)""", (session_id,bind,now,now)).fetchone():
            raise ValidationError("请先用文库账号密码登录。")
        old = db.execute("SELECT * FROM discord_access WHERE discord_id=?", (uid,)).fetchone()
        if old and old["user_id"]:
            if not db.execute("SELECT 1 FROM users WHERE id=? AND status='active'", (old["user_id"],)).fetchone():
                raise ValidationError("账号已停用，请联系管理员。")
            if not old["local"]:
                db.execute("UPDATE discord_consent SET home=? WHERE discord_id=?", (old["user_id"],uid))
        previous = db.execute("SELECT discord_id FROM discord_access WHERE user_id=?", (bind,)).fetchone()
        if previous and previous[0] != uid:
            self._detach_discord(db, previous[0])
        self._detach_discord(db, uid)
        db.execute("""INSERT INTO discord_access VALUES(?,?,?,?,?,?,?,1)
            ON CONFLICT(discord_id) DO UPDATE SET user_id=excluded.user_id,local=1,
            guild=excluded.guild,channel=excluded.channel,joined=excluded.joined,
            verified=excluded.verified,interaction=excluded.interaction""",
            (uid,guild,channel,joined,now,consent[0],bind))

    def discord_login(self, uid, guild, channel, joined, name, address, device, bind=None, challenge=None,
                      ticket=None, notice=None, session_id=None):
        self._ensure_login_history()
        now = time.time()
        with self._connection(write=True) as db:
            if notice and bind:
                return self._bind_discord(db, uid, guild, channel, joined, bind, ticket or '', notice, session_id)
            if notice and not db.execute("""SELECT 1 FROM discord_consent WHERE discord_id=?
                    AND guild=? AND notice=? AND joined=?""", (uid,guild,notice,joined)).fetchone():
                raise ValidationError("请加入 Discord 服务器，阅读公告并同意协议后，在指定频道开通文库权限。")
            access = db.execute("""SELECT * FROM discord_access WHERE discord_id=? AND guild=?
                AND channel=? AND joined=?""", (uid, guild, channel, joined)).fetchone()
            if not access:
                raise ValidationError(DISCORD_ACCESS_REQUIRED)
            user_id = access["user_id"]
            if bind:
                if user_id or db.execute("SELECT 1 FROM discord_access WHERE user_id=?", (bind,)).fetchone():
                    raise ValidationError("账号已有绑定，请勿重复绑定。")
                self._require_user(db, bind)
                db.execute("UPDATE discord_access SET user_id=?,local=1 WHERE discord_id=?", (bind, uid))
                return
            if not user_id:
                user_id = _id()
                db.execute("""INSERT INTO users VALUES (?,?,?,'!discord','member','active',0,1,?,?)""",
                           (user_id, "dc_" + secrets.token_hex(12), name[:100], now, now))
                db.execute("INSERT INTO user_settings(user_id,updated_at) VALUES (?,?)", (user_id, now))
                db.execute("UPDATE discord_access SET user_id=? WHERE discord_id=?", (user_id, uid))
            row = db.execute("SELECT * FROM users WHERE id=?", (user_id,)).fetchone()
            if row["status"] != "active":
                raise ValidationError("账号已停用，请联系管理员。")
            token, sid = secrets.token_urlsafe(48), _id()
            self._issue_session(db, row, now, token, sid, address, device)
            db.execute("INSERT INTO discord_sessions VALUES(?,?,?)", (sid, uid, now))
            if challenge:
                code = secrets.token_urlsafe(16)
                digest = hashlib.sha256((challenge + code).encode()).hexdigest()
                db.execute("DELETE FROM discord_codes WHERE expires<=?", (now,))
                db.execute("INSERT INTO discord_codes VALUES(?,?,?)", (digest, sid, now + 300))
                return code
            return token

    def redeem_discord(self, challenge, code):
        digest = hashlib.sha256((challenge + code).encode()).hexdigest()
        with self._connection(write=True) as db:
            row = db.execute("SELECT session_id FROM discord_codes WHERE digest=? AND expires>?",
                             (digest, time.time())).fetchone()
            if not row:
                return None
            db.execute("DELETE FROM discord_codes WHERE digest=?", (digest,))
            token = secrets.token_urlsafe(48)
            db.execute("UPDATE sessions SET token_hash=? WHERE id=?",
                       (hashlib.sha256(token.encode()).hexdigest(), row[0]))
            return token

    def check_discord_session(self, sid, config):
        with self._connection() as db:
            row = db.execute("""SELECT * FROM discord_sessions JOIN discord_access USING(discord_id)
                WHERE session_id=?""", (sid,)).fetchone()
        if not row or row["checked"] > time.time() - 6 * 3600:
            return True
        allowed = (row["guild"] == config.guild and row["channel"] == config.channel
                   and config.membership(row["discord_id"]) == row["joined"])
        with self._connection(write=True) as db:
            if allowed:
                db.execute("UPDATE discord_sessions SET checked=? WHERE session_id=?", (time.time(), sid))
            else:
                db.execute("DELETE FROM sessions WHERE id=?", (sid,))
        return allowed

    def _ensure_login_history(self):
        if self._login_history_initialized:
            return
        with self._connection(write=True) as connection:
            for statement in LOGIN_HISTORY_SCHEMA:
                connection.execute(statement)
        self._login_history_initialized = True

    def list_logins(self, user_id, limit=20, cursor=None):
        self._ensure_login_history()
        limit, after = self._page(limit, cursor)
        where = " AND (created_at<? OR (created_at=? AND id<?))" if after else ""
        arguments = (user_id, time.time() - 180 * DAY) + ((after[0], after[0], after[1]) if after else ()) + (limit + 1,)
        with self._connection() as connection:
            rows = connection.execute("SELECT id,created_at,address,device_label FROM login_history WHERE user_id=? AND created_at>?" + where + " ORDER BY created_at DESC,id DESC LIMIT ?", arguments).fetchall()
        return self._paged(rows, limit, "created_at", dict)

    def get_session(self, raw_token):
        if not isinstance(raw_token, str) or not 20 <= len(raw_token) <= 256:
            return None
        now = time.time()
        digest = hashlib.sha256(raw_token.encode()).hexdigest()
        with self._connection() as connection:
            row = connection.execute("SELECT s.* FROM sessions s JOIN users u ON u.id=s.user_id AND u.auth_version=s.auth_version WHERE s.token_hash=? AND s.revoked_at IS NULL AND s.idle_expires_at>? AND s.absolute_expires_at>? AND u.status='active'", (digest, now, now)).fetchone()
            if not row:
                return None
            user = connection.execute("SELECT * FROM users WHERE id=?", (row["user_id"],)).fetchone()
            result = {key: row[key] for key in ("id", "user_id", "created_at", "last_seen_at", "idle_expires_at", "absolute_expires_at", "device_label", "auth_version")}
            result.update(user=self._user(user), settings=self._settings(connection, row["user_id"]))
        if row["last_seen_at"] < now - 300:
            with self._connection(write=True) as connection:
                connection.execute("UPDATE sessions SET last_seen_at=?,idle_expires_at=MIN(?,absolute_expires_at) WHERE id=? AND revoked_at IS NULL AND last_seen_at<?", (now, now + 7 * DAY, row["id"], now - 300))
        return result

    def get_resource_session(self, session_id):
        """Read a live session for a verified resource ticket without extending it."""
        if not isinstance(session_id, str) or not 1 <= len(session_id) <= 128:
            return None
        now = time.time()
        with self._connection() as connection:
            row = connection.execute(
                "SELECT s.* FROM sessions s JOIN users u ON u.id=s.user_id "
                "AND u.auth_version=s.auth_version WHERE s.id=? AND s.revoked_at IS NULL "
                "AND s.idle_expires_at>? AND s.absolute_expires_at>? AND u.status='active'",
                (session_id, now, now)).fetchone()
            if not row:
                return None
            user = connection.execute("SELECT * FROM users WHERE id=?", (row["user_id"],)).fetchone()
            result = {key: row[key] for key in ("id", "user_id", "created_at", "last_seen_at",
                      "idle_expires_at", "absolute_expires_at", "device_label", "auth_version")}
            result.update(user=self._user(user), settings=self._settings(connection, row["user_id"]))
            return result

    def list_sessions(self, user_id):
        now = time.time()
        with self._connection() as connection:
            self._require_user(connection, user_id)
            return [dict(row) for row in connection.execute("SELECT id,created_at,last_seen_at,device_label,absolute_expires_at,idle_expires_at FROM sessions WHERE user_id=? AND revoked_at IS NULL AND absolute_expires_at>? AND idle_expires_at>? ORDER BY last_seen_at DESC", (user_id, now, now))]

    def revoke_session(self, user_id, session_id=None):
        with self._connection(write=True) as connection:
            if session_id is None:
                connection.execute("DELETE FROM sessions WHERE user_id=?", (user_id,))
            else:
                cursor = connection.execute("DELETE FROM sessions WHERE user_id=? AND id=?", (user_id, session_id))
                if not cursor.rowcount:
                    raise NotFound("Session not found")

    def change_password(self, user_id, old_password, new_password):
        with self._connection() as connection:
            user = self._require_user(connection, user_id)
        try:
            PASSWORDS.verify(user["password_hash"], old_password)
        except (VerificationError, InvalidHashError, TypeError) as exc:
            raise AuthenticationError("Current password is incorrect") from exc
        encoded = PASSWORDS.hash(_password(new_password))
        with self._connection(write=True) as connection:
            changed = connection.execute("UPDATE users SET password_hash=?,must_change_password=0,auth_version=auth_version+1,updated_at=? WHERE id=? AND password_hash=? AND status='active'", (encoded, time.time(), user_id, user["password_hash"]))
            if not changed.rowcount:
                raise AuthenticationError("Account changed; sign in again")
            connection.execute("DELETE FROM sessions WHERE user_id=?", (user_id,))

    def begin_search(self, user_id, query, settings_snapshot, scope_version):
        query_json, snapshot = _json(query), _json(settings_snapshot)
        if not isinstance(query, (str, dict)) or not isinstance(settings_snapshot, dict):
            raise ValidationError("Invalid search data")
        if not (query.strip() if isinstance(query, str) else any(query.get(key) for key in ("query", "dir", "before", "after"))):
            return None
        identifier, now = _id(), time.time()
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            settings = self._settings(connection, user_id)
            if not settings["search_history_enabled"]:
                return None
            connection.execute("INSERT INTO search_history VALUES(?,?,?,?,?,?,'pending',?,?,NULL,NULL)", (identifier, user_id, query_json, hashlib.sha256(query_json.encode()).hexdigest(), snapshot, str(scope_version)[:200], settings["search_epoch"], now))
            self._cap(connection, "search_history", user_id, "created_at", 100, "status='pending'")
        return identifier

    @staticmethod
    def _search(row):
        result = dict(row)
        result["query"] = json.loads(result.pop("query_json"))
        result["settings_snapshot"] = json.loads(result["settings_snapshot"])
        return result

    def get_search(self, user_id, search_id):
        with self._connection() as connection:
            row = connection.execute("SELECT * FROM search_history WHERE user_id=? AND id=? AND ((status='success' AND completed_at>?) OR (status IN ('pending','failed') AND created_at>?))", (user_id, search_id, time.time() - 90 * DAY, time.time() - DAY)).fetchone()
            if not row:
                raise NotFound("Search not found")
            return self._search(row)

    def complete_search(self, user_id, search_id, query, settings_snapshot, result_count, recommendation_ids=None):
        encoded, snapshot = _json(query), _json(settings_snapshot)
        _integer(result_count)
        if recommendation_ids:
            self._ensure_recommendations()
        with self._connection(write=True) as connection:
            settings = self._settings(connection, user_id)
            if not settings["search_history_enabled"]:
                return False
            # The original semantic query must match; snapshots may reflect current hard limits.
            changed = connection.execute("UPDATE search_history SET status='success',completed_at=?,result_count=?,settings_snapshot=? WHERE id=? AND user_id=? AND status='pending' AND history_epoch=? AND query_json=? AND created_at>?", (time.time(), result_count, snapshot, search_id, user_id, settings["search_epoch"], encoded, time.time() - DAY))
            if changed.rowcount:
                self._cap(connection, "search_history", user_id, "completed_at", 500, "status='success'")
                if recommendation_ids:
                    self._save_recommendations(connection, user_id, recommendation_ids, query.get("query", ""))
            return bool(changed.rowcount)

    def fail_search(self, user_id, search_id):
        with self._connection(write=True) as connection:
            connection.execute("UPDATE search_history SET status='failed' WHERE user_id=? AND id=? AND status='pending'", (user_id, search_id))

    @staticmethod
    def _page(limit, cursor):
        limit = _integer(limit, 1, 100)
        if not cursor:
            return limit, None
        try:
            decoded = json.loads(base64.urlsafe_b64decode(str(cursor) + "=" * (-len(str(cursor)) % 4)))
            if not isinstance(decoded, list) or len(decoded) != 2 or not isinstance(decoded[0], (float, int)) or not math.isfinite(decoded[0]) or not isinstance(decoded[1], str) or len(decoded[1]) > 100:
                raise ValueError()
            return limit, decoded
        except (ValueError, TypeError, OverflowError) as exc:
            raise ValidationError("Invalid cursor") from exc

    @staticmethod
    def _paged(rows, limit, time_key, convert):
        has_more = len(rows) > limit
        items = [convert(row) for row in rows[:limit]]
        cursor = base64.urlsafe_b64encode(_json([items[-1][time_key], items[-1]["id"]]).encode()).decode().rstrip("=") if has_more else None
        return {"items": items, "next_cursor": cursor}

    def list_searches(self, user_id, limit=20, cursor=None):
        limit, after = self._page(limit, cursor)
        where = " AND (completed_at<? OR (completed_at=? AND id<?))" if after else ""
        arguments = (user_id, time.time() - 90 * DAY) + ((after[0], after[0], after[1]) if after else ()) + (limit + 1,)
        with self._connection() as connection:
            rows = connection.execute("SELECT * FROM search_history WHERE user_id=? AND status='success' AND completed_at>?" + where + " ORDER BY completed_at DESC,id DESC LIMIT ?", arguments).fetchall()
        return self._paged(rows, limit, "completed_at", self._search)

    def delete_search(self, user_id, search_id=None):
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            if search_id is None:
                connection.execute("DELETE FROM search_history WHERE user_id=?", (user_id,))
            elif not connection.execute("DELETE FROM search_history WHERE user_id=? AND id=?", (user_id, search_id)).rowcount:
                raise NotFound("Search not found")
            connection.execute("UPDATE user_settings SET search_epoch=search_epoch+1,updated_at=? WHERE user_id=?", (time.time(), user_id))
            # Pending requests belonging to any previous generation cannot complete.

    def register_document(self, library_key, source_url, source_path, ipath="", rcludi="", title="", format="",
                          content_version="", *, keep_metadata=False):
        with self._connection(write=True) as connection:
            return self._register_document(connection, library_key, source_url, source_path,
                                           ipath, rcludi, title, format, content_version,
                                           keep_metadata=keep_metadata)

    def register_documents(self, documents, *, shelf_user_id=None):
        """Register a result page with one commit, preserving input order."""
        if not documents:
            return []
        with self._connection(write=True) as connection:
            refs = [self._register_document(connection, **document) for document in documents]
            if shelf_user_id:
                for ref in refs:
                    if ref:
                        ref['on_shelf'] = bool(connection.execute(
                            "SELECT 1 FROM bookshelf WHERE user_id=? AND document_id=?",
                            (shelf_user_id, ref['id'])).fetchone())
            return refs

    def reader_candidates(self, library_key, paths):
        """Keep indexed books without a recognized suffix, without registering unrelated files."""
        with self._connection() as connection:
            for path in paths:
                if os.path.splitext(path)[1].lower().lstrip('.') not in FORMATS:
                    key = _locator_key([path, ''])
                    row = connection.execute(
                        "SELECT format FROM document_refs WHERE library_key=? AND locator_key=?",
                        (library_key, key)).fetchone()
                    if not row or row['format'] not in FORMATS:
                        continue
                yield path

    @staticmethod
    def _register_document(connection, library_key, source_url, source_path, ipath="", rcludi="", title="", format="",
                           content_version="", *, keep_metadata=False):
        if not all(isinstance(value, str) for value in (library_key, source_url, source_path, ipath, rcludi, title, format, content_version)) or not library_key or not (source_url or source_path):
            raise ValidationError("Invalid document locator")
        if source_path:
            source_path = os.path.realpath(source_path)
            identity = [source_path, ipath]
        else:
            identity = [source_url, ipath]
        locator_key = _locator_key(identity)
        row = connection.execute("SELECT * FROM document_refs WHERE library_key=? AND locator_key=?", (library_key, locator_key)).fetchone()
        if keep_metadata and (row["format"] if row else format) not in FORMATS:
            return None
        if row:
            actual = [row["source_path"], row["ipath"]] if row["source_path"] else [row["source_url"], row["ipath"]]
            if actual != identity:
                raise ConflictError("Document locator digest collision")
            identifier = row["id"]
            if keep_metadata:
                connection.execute("UPDATE document_refs SET content_version=?,last_verified_at=? WHERE id=?",
                                   (content_version, time.time(), identifier))
            else:
                connection.execute("UPDATE document_refs SET source_url=?,rcludi=?,title=?,format=?,content_version=?,last_verified_at=? WHERE id=?", (source_url, rcludi, title, format.lower(), content_version, time.time(), identifier))
        else:
            identifier = _id()
            connection.execute("INSERT INTO document_refs VALUES(?,?,?,?,?,?,?,?,?,?,?)", (identifier, library_key, locator_key, source_url, source_path, ipath, rcludi, title, format.lower(), content_version, time.time()))
        return dict(connection.execute("SELECT * FROM document_refs WHERE id=?", (identifier,)).fetchone())

    def get_document(self, document_id):
        with self._connection() as connection:
            row = connection.execute("SELECT * FROM document_refs WHERE id=?", (document_id,)).fetchone()
            if not row:
                raise NotFound("Document not found")
            return dict(row)

    def _ensure_recommendations(self):
        if self._recommendations_initialized:
            return
        with self._connection() as connection:
            tables = connection.execute(
                "SELECT COUNT(*) FROM sqlite_master WHERE type='table' "
                "AND name IN ('random_batches','search_recommendations')").fetchone()[0]
        if tables != 2:
            with self._connection(write=True) as connection:
                for statement in RECOMMENDATION_SCHEMA:
                    connection.execute(statement)
        self._recommendations_initialized = True

    def random_batch(self, user_id, day, advance=False):
        self._ensure_recommendations()
        with self._connection(write=advance) as connection:
            if advance:
                connection.execute(
                    "INSERT INTO random_batches(user_id,day,batch) VALUES (?,?,1) "
                    "ON CONFLICT(user_id) DO UPDATE SET day=excluded.day, "
                    "batch=CASE WHEN day=excluded.day THEN batch+1 ELSE 1 END", (user_id, day))
            row = connection.execute("SELECT batch FROM random_batches WHERE user_id=? AND day=?",
                                     (user_id, day)).fetchone()
            return row[0] if row else 0

    def _save_recommendations(self, connection, user_id, document_ids, source_query):
        if not isinstance(source_query, str) or not isinstance(document_ids, (list, tuple)):
            raise ValidationError("Invalid search recommendations")
        if not all(isinstance(identifier, str) and identifier for identifier in document_ids):
            raise ValidationError("Invalid document identity")
        now = time.time()
        for document_id in dict.fromkeys(document_ids):
            changed = connection.execute(
                "INSERT INTO search_recommendations(user_id,document_id,source_query,updated_at) "
                "SELECT ?,id,?,? FROM document_refs WHERE id=? "
                "ON CONFLICT(user_id,document_id) DO UPDATE SET source_query=excluded.source_query,updated_at=excluded.updated_at",
                (user_id, source_query[:200], now, document_id))
            if not changed.rowcount:
                raise NotFound("Document not found")
        self._cap(connection, "search_recommendations", user_id, "updated_at", 60)

    def add_recommendations(self, user_id, document_ids, source_query=''):
        self._ensure_recommendations()
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            self._save_recommendations(connection, user_id, document_ids, source_query)

    def remove_recommendation(self, user_id, document_id):
        self._ensure_recommendations()
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            if not connection.execute("DELETE FROM search_recommendations WHERE user_id=? AND document_id=?", (user_id, document_id)).rowcount:
                raise NotFound("Recommendation not found")

    def list_recommendations(self, user_id, limit=60, library_key=None):
        limit = _integer(limit, 1, 60)
        self._ensure_recommendations()
        where = " AND d.library_key=?" if library_key is not None else ""
        arguments = (user_id,) + ((library_key,) if library_key is not None else ()) + (limit,)
        with self._connection() as connection:
            self._require_user(connection, user_id)
            rows = connection.execute(
                "SELECT r.document_id,r.source_query,r.updated_at,d.title,d.format,d.source_path,d.ipath,d.library_key "
                "FROM search_recommendations r JOIN document_refs d ON d.id=r.document_id WHERE r.user_id=?" + where +
                " ORDER BY r.updated_at DESC,r.rowid DESC LIMIT ?", arguments).fetchall()
            return [dict(row) for row in rows]

    def _ensure_shares(self):
        if self._shares_initialized:
            return
        with self._connection() as connection:
            exists = connection.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name='share_links'").fetchone()
        if not exists:
            with self._connection(write=True) as connection:
                for statement in SHARE_SCHEMA:
                    connection.execute(statement)
        self._shares_initialized = True

    @staticmethod
    def _share(row):
        result = _document_summary(row)
        result["expired"] = result["expires_at"] <= time.time()
        return result

    def create_share(self, user_id, document_id, expires_days=7):
        days = _integer(expires_days, 1, 3650)
        self._ensure_shares()
        identifier, token, now = _id(), secrets.token_urlsafe(48), time.time()
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            document = connection.execute("SELECT * FROM document_refs WHERE id=?", (document_id,)).fetchone()
            if not document:
                raise NotFound("Document not found")
            if document["format"] not in FORMATS | {"folder"}:
                raise ValidationError("This document format cannot be shared")
            connection.execute("INSERT INTO share_links VALUES(?,?,?,?,?,?,?)", (identifier, user_id, document_id, token, now, now + days * DAY, now))
            row = connection.execute("SELECT s.*,d.title,d.format,d.source_path FROM share_links s JOIN document_refs d ON d.id=s.document_id WHERE s.id=?", (identifier,)).fetchone()
            return self._share(row)

    def list_shares(self, user_id, limit=20, cursor=None):
        limit, after = self._page(limit, cursor)
        self._ensure_shares()
        where = " AND (s.created_at<? OR (s.created_at=? AND s.id<?))" if after else ""
        arguments = (user_id,) + ((after[0], after[0], after[1]) if after else ()) + (limit + 1,)
        with self._connection() as connection:
            self._require_user(connection, user_id)
            rows = connection.execute("SELECT s.*,d.title,d.format,d.source_path FROM share_links s JOIN document_refs d ON d.id=s.document_id WHERE s.user_id=?" + where + " ORDER BY s.created_at DESC,s.id DESC LIMIT ?", arguments).fetchall()
        return self._paged(rows, limit, "created_at", self._share)

    def get_public_share(self, token):
        if not isinstance(token, str) or not re.fullmatch(r"[A-Za-z0-9_-]{64}", token):
            return None
        self._ensure_shares()
        with self._connection() as connection:
            row = connection.execute("SELECT s.*,d.title,d.format,d.source_path FROM share_links s JOIN users u ON u.id=s.user_id AND u.status='active' JOIN document_refs d ON d.id=s.document_id WHERE s.token=? AND s.expires_at>?", (token, time.time())).fetchone()
            return self._share(row) if row else None

    def update_share(self, user_id, share_id, expires_days=7):
        days = _integer(expires_days, 1, 3650)
        self._ensure_shares()
        now = time.time()
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            changed = connection.execute("UPDATE share_links SET expires_at=?,updated_at=? WHERE id=? AND user_id=?", (now + days * DAY, now, share_id, user_id))
            if not changed.rowcount:
                raise NotFound("Share link not found")
            row = connection.execute("SELECT s.*,d.title,d.format,d.source_path FROM share_links s JOIN document_refs d ON d.id=s.document_id WHERE s.id=? AND s.user_id=?", (share_id, user_id)).fetchone()
            return self._share(row)

    def delete_share(self, user_id, share_id):
        self._ensure_shares()
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            if not connection.execute("DELETE FROM share_links WHERE id=? AND user_id=?", (share_id, user_id)).rowcount:
                raise NotFound("Share link not found")
        return {"id": share_id, "deleted": True}

    @staticmethod
    def _progress(row):
        if not row:
            return None
        result = dict(row)
        result["position"] = json.loads(result.pop("position_json"))
        return result

    def _get_progress(self, connection, user_id, document_id):
        return self._progress(connection.execute("SELECT p.* FROM reading_progress p WHERE p.user_id=? AND p.document_id=? AND (p.updated_at>? OR " + _shelf_protects_progress("p") + ")", (user_id, document_id, time.time() - 365 * DAY)).fetchone())

    def get_progress(self, user_id, document_id):
        with self._connection() as connection:
            self._require_user(connection, user_id)
            return self._get_progress(connection, user_id, document_id)

    @staticmethod
    def _cap(connection, table, user_id, time_key, count, condition="1=1"):
        # Identifiers and conditions originate exclusively from this module.
        if table == "reading_progress":
            condition = "(" + condition + ") AND NOT " + _shelf_protects_progress(table)
        elif table == "folder_resume":
            condition = "(" + condition + ") AND NOT " + _shelf_protects_folder(table)
        connection.execute("DELETE FROM " + table + " WHERE user_id=? AND " + condition + " AND rowid NOT IN (SELECT rowid FROM " + table + " WHERE user_id=? AND " + condition + " ORDER BY " + time_key + " DESC,rowid DESC LIMIT ?)", (user_id, user_id, count))

    def _ensure_leaderboards(self):
        if self._leaderboards_initialized:
            return
        with self._connection(write=True) as connection:
            # Check under the write lock so multiple workers backfill existing shelves only once.
            backfill = not connection.execute(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='bookshelf_additions'").fetchone()
            for statement in LEADERBOARD_SCHEMA:
                connection.execute(statement)
            if backfill:
                connection.create_function("reading_day_start", 1, _reading_day_start)
                connection.execute("""
                    INSERT INTO bookshelf_additions(document_id,day_start,additions)
                    SELECT document_id,reading_day_start(added_at),COUNT(*) FROM bookshelf GROUP BY 1,2
                """)
        self._leaderboards_initialized = True

    @staticmethod
    def _record_reading_open(connection, document_id, read_id, now, user_id):
        if not isinstance(read_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{16,100}", read_id):
            raise ValidationError("无效读次回执")
        inserted = connection.execute(
            "INSERT INTO reading_opens VALUES(?,?,?) ON CONFLICT(id) DO NOTHING",
            (read_id, document_id, now))

        if inserted.rowcount and user_id is not None:
            connection.execute("""
                INSERT INTO latest_reader_days(library_key,user_id,day_start)
                SELECT library_key,?,? FROM document_refs WHERE id=?
                ON CONFLICT(library_key,user_id) DO UPDATE SET day_start=excluded.day_start
                WHERE excluded.day_start > latest_reader_days.day_start
            """, (user_id, _reading_day_start(now), document_id))

    def today_reader_count(self, library_key):
        self._ensure_leaderboards()
        with self._connection() as connection:
            return connection.execute(
                "SELECT COUNT(*) FROM latest_reader_days WHERE library_key=? AND day_start=?",
                (library_key, _reading_day_start(time.time()))).fetchone()[0]

    def record_reading_open(self, document_id, read_id, user_id=None):
        self._ensure_leaderboards()
        with self._connection(write=True) as connection:
            self._record_reading_open(connection, document_id, read_id, time.time(), user_id)

    def reading_open_counts(self, library_key, days=None):
        return self._leaderboard_counts(library_key, days, "o.opened_at", """
            SELECT d.id,d.source_path,d.format,COUNT(*) AS reads
            FROM document_refs d JOIN reading_opens o ON o.document_id=d.id WHERE d.library_key=?
        """)

    def bookshelf_add_counts(self, library_key, days=None):
        # Saved container members have no standalone reader link.
        return self._leaderboard_counts(library_key, days, "a.day_start", """
            SELECT d.id,d.source_path,d.format,SUM(a.additions) AS favorites
            FROM document_refs d JOIN bookshelf_additions a ON a.document_id=d.id
            WHERE d.library_key=? AND d.ipath=''
        """)

    def _leaderboard_counts(self, library_key, days, time_column, query):
        self._ensure_leaderboards()
        arguments = (library_key,)
        if days is not None:
            query += f" AND {time_column}>=?"
            day_start = _reading_day_start(time.time())
            arguments += (day_start - (days - 1) * DAY,)
        with self._connection() as connection:
            return [dict(row) for row in connection.execute(query + " GROUP BY d.id", arguments)]

    def open_reading(self, user_id, document_id, reading_epoch, progress_epoch, folder_key=None, read_id=None):
        _integer(reading_epoch)
        _integer(progress_epoch)
        if folder_key is not None and (not isinstance(folder_key, str) or not folder_key or len(folder_key) > 4096):
            raise ValidationError("Invalid folder identity")
        if read_id is not None:
            self._ensure_leaderboards()
        now = time.time()
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            settings = self._settings(connection, user_id)
            document = connection.execute("SELECT * FROM document_refs WHERE id=?", (document_id,)).fetchone()
            if not document:
                raise NotFound("Document not found")
            if read_id is not None:
                self._record_reading_open(connection, document_id, read_id, now, user_id)
            reading_valid = settings["reading_history_enabled"] and reading_epoch == settings["reading_epoch"]
            progress_valid = settings["progress_sync_enabled"] and progress_epoch == settings["progress_epoch"]
            if reading_valid:
                connection.execute("INSERT INTO reading_history VALUES(?,?,?,?,?,?) ON CONFLICT(user_id,document_id) DO UPDATE SET title_snapshot=excluded.title_snapshot,last_opened_at=excluded.last_opened_at", (_id(), user_id, document_id, document["title"], now, now))
                self._cap(connection, "reading_history", user_id, "last_opened_at", 1000)
            if progress_valid:
                # Expired rows must not restore old progress or block a fresh explicit open.
                connection.execute("DELETE FROM reading_progress WHERE user_id=? AND document_id=? AND updated_at<=? AND NOT " + _shelf_protects_progress("reading_progress"), (user_id, document_id, now - 365 * DAY))
                connection.execute("INSERT OR IGNORE INTO reading_progress(user_id,document_id,position_json,content_version,updated_at) VALUES(?,?,'{}',?,?)", (user_id, document_id, document["content_version"], now))
                self._cap(connection, "reading_progress", user_id, "updated_at", 1000)
                if folder_key:
                    connection.execute("INSERT INTO folder_resume VALUES(?,?,?,1,?) ON CONFLICT(user_id,folder_key) DO UPDATE SET last_document_id=excluded.last_document_id,revision=folder_resume.revision+1,updated_at=excluded.updated_at", (user_id, folder_key, document_id, now))
                    self._cap(connection, "folder_resume", user_id, "updated_at", 1000)
            return {"progress": self._get_progress(connection, user_id, document_id), "settings": settings, "reading_recorded": reading_valid, "progress_enabled": progress_valid}

    @staticmethod
    def _position(position, document_format):
        if not isinstance(position, dict):
            raise ValidationError("Position must be a structured object")
        if document_format and document_format not in FORMATS:
            raise ValidationError("This document format does not support progress")
        if "version" in position:
            _integer(position["version"], 1, 10)
        # Never accept a document source or executable object as a position.
        blocked = {"source_path", "source_url", "path", "url", "__proto__", "constructor", "prototype"}
        def inspect(value, depth=0):
            if depth > 8:
                raise ValidationError("Position nesting exceeds limit")
            if isinstance(value, dict):
                for key, child in value.items():
                    if not isinstance(key, str) or key in blocked or len(key) > 100:
                        raise ValidationError("Invalid position field")
                    inspect(child, depth + 1)
            elif isinstance(value, list):
                if len(value) > 256:
                    raise ValidationError("Position list exceeds limit")
                for child in value:
                    inspect(child, depth + 1)
            elif isinstance(value, str):
                if len(value) > 4096 or "\x00" in value:
                    raise ValidationError("Position text exceeds limit")
            elif value is not None and not isinstance(value, (int, float, bool)):
                raise ValidationError("Unsupported position value")
        inspect(position)
        return _json(position)

    def save_progress(self, user_id, document_id, position, revision, writer_id, writer_seq, epoch, content_version="", progress=None):
        _integer(revision)
        _integer(writer_seq, 1)
        _integer(epoch)
        if not isinstance(writer_id, str) or not 1 <= len(writer_id) <= 128:
            raise ValidationError("Invalid writer identity")
        if progress is not None and (isinstance(progress, bool) or not isinstance(progress, (int, float)) or not math.isfinite(progress) or not 0 <= progress <= 100):
            raise ValidationError("Invalid progress")
        # JSON validation occurs before the write transaction.
        preliminary = self.get_document(document_id)
        encoded = self._position(position, preliminary["format"])
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            settings = self._settings(connection, user_id)
            current = self._get_progress(connection, user_id, document_id)
            if not settings["progress_sync_enabled"] or settings["progress_epoch"] != epoch:
                raise ConflictError("Progress synchronization context expired; reopen the document", current=current)
            if current is None:
                raise ConflictError("Open the document again before saving progress", current=None)
            if current["writer_id"] == writer_id and writer_seq == current["writer_seq"] and encoded == _json(current["position"]) and revision + 1 == current["revision"]:
                return current  # An identical network retry is idempotent.
            if revision != current["revision"] or (current["writer_id"] == writer_id and writer_seq <= current["writer_seq"]):
                raise ConflictError("Progress has changed on another page or device", current=current)
            document = connection.execute("SELECT content_version FROM document_refs WHERE id=?", (document_id,)).fetchone()
            if content_version and content_version != document["content_version"]:
                raise ConflictError("Document content changed; reopen before saving", current=current)
            changed = connection.execute("UPDATE reading_progress SET position_json=?,position_version=?,content_version=?,revision=revision+1,writer_id=?,writer_seq=?,progress=?,origin='reading',updated_at=? WHERE user_id=? AND document_id=? AND revision=?", (encoded, position.get("version", 1), document["content_version"], writer_id, writer_seq, progress, time.time(), user_id, document_id, revision))
            if not changed.rowcount:
                raise ConflictError("Progress changed while saving", current=self._get_progress(connection, user_id, document_id))
            return self._get_progress(connection, user_id, document_id)

    def list_readings(self, user_id, limit=20, cursor=None):
        limit, after = self._page(limit, cursor)
        where = " AND (r.last_opened_at<? OR (r.last_opened_at=? AND r.id<?))" if after else ""
        now = time.time()
        arguments = (user_id, now - 365 * DAY, user_id, now - 180 * DAY) + ((after[0], after[0], after[1]) if after else ()) + (limit + 1,)
        with self._connection() as connection:
            rows = connection.execute("""
                SELECT r.*,d.title,d.format,d.source_path,d.content_version,p.revision,
                       r.document_id IN (SELECT last_document_id FROM folder_resume WHERE user_id=?) AS has_folder_resume,
                       CASE WHEN p.origin!='import' THEN p.progress END AS progress
                FROM reading_history r JOIN document_refs d ON d.id=r.document_id
                LEFT JOIN reading_progress p ON p.user_id=r.user_id AND p.document_id=r.document_id
                     AND (p.updated_at>? OR """ + _shelf_protects_progress("p") + """)
                WHERE r.user_id=? AND r.last_opened_at>?""" + where +
                " ORDER BY r.last_opened_at DESC,r.id DESC LIMIT ?", arguments).fetchall()
        return self._paged(rows, limit, "last_opened_at", _document_summary)

    def list_reading_progress(self, user_id, limit=20, cursor=None, *, without_history=False):
        limit, after = self._page(limit, cursor)
        now = time.time()
        where = ""
        arguments = [user_id, now - 365 * DAY]
        if without_history:
            # Exclude the entire visible history, including books on later pages.
            where += """ AND NOT EXISTS (SELECT 1 FROM reading_history r
                         WHERE r.user_id=p.user_id AND r.document_id=p.document_id AND r.last_opened_at>?)"""
            arguments.append(now - 180 * DAY)
        if after:
            where += " AND (p.updated_at<? OR (p.updated_at=? AND p.document_id<?))"
            arguments.extend((after[0], after[0], after[1]))
        arguments.append(limit + 1)
        with self._connection() as connection:
            rows = connection.execute("""
                SELECT p.document_id AS id,p.document_id,p.updated_at,p.revision,d.title,d.format,d.source_path,
                       CASE WHEN p.origin!='import' THEN p.progress END AS progress
                FROM reading_progress p JOIN document_refs d ON d.id=p.document_id
                WHERE p.user_id=? AND p.revision>0 AND (p.updated_at>? OR
                """ + _shelf_protects_progress("p") + ")" + where +
                " ORDER BY p.updated_at DESC,p.document_id DESC LIMIT ?", arguments).fetchall()
        return self._paged(rows, limit, "updated_at", _document_summary)

    def delete_reading(self, user_id, document_id=None, clear_progress=False):
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            if document_id is None:
                connection.execute("DELETE FROM reading_history WHERE user_id=?", (user_id,))
            elif not connection.execute("DELETE FROM reading_history WHERE user_id=? AND document_id=?", (user_id, document_id)).rowcount:
                raise NotFound("Reading history not found")
            connection.execute("UPDATE user_settings SET reading_epoch=reading_epoch+1,updated_at=? WHERE user_id=?", (time.time(), user_id))
            if clear_progress:
                self._clear_progress(connection, user_id, document_id)

    @staticmethod
    def _clear_progress(connection, user_id, document_id):
        if document_id is None:
            connection.execute("DELETE FROM reading_progress WHERE user_id=?", (user_id,))
            connection.execute("DELETE FROM folder_resume WHERE user_id=?", (user_id,))
        else:
            connection.execute("DELETE FROM reading_progress WHERE user_id=? AND document_id=?", (user_id, document_id))
            connection.execute("DELETE FROM folder_resume WHERE user_id=? AND last_document_id=?", (user_id, document_id))
        connection.execute("UPDATE user_settings SET progress_epoch=progress_epoch+1,updated_at=? WHERE user_id=?", (time.time(), user_id))

    def clear_progress(self, user_id, document_id=None):
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            self._clear_progress(connection, user_id, document_id)

    def get_folder_resume(self, user_id, folder_key):
        with self._connection() as connection:
            row = connection.execute("SELECT * FROM folder_resume WHERE user_id=? AND folder_key=? AND (updated_at>? OR " + _shelf_protects_folder("folder_resume") + ")", (user_id, folder_key, time.time() - 365 * DAY)).fetchone()
            return dict(row) if row else None

    def has_folder_resume(self, user_id):
        with self._connection() as connection:
            return connection.execute("SELECT 1 FROM folder_resume WHERE user_id=? LIMIT 1", (user_id,)).fetchone() is not None

    def add_to_shelf(self, user_id, document_id):
        self._ensure_leaderboards()
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            if not connection.execute("SELECT 1 FROM document_refs WHERE id=?", (document_id,)).fetchone():
                raise NotFound("Document not found")
            now = time.time()
            added = connection.execute(
                "INSERT INTO bookshelf VALUES(?,?,?,?) ON CONFLICT(user_id,document_id) DO NOTHING",
                (user_id, document_id, now, now))
            if added.rowcount:
                connection.execute("""
                    INSERT INTO bookshelf_additions(document_id,day_start,additions) VALUES(?,?,1)
                    ON CONFLICT(document_id,day_start) DO UPDATE SET additions=additions+1
                """, (document_id, _reading_day_start(now)))
        return {"document_id": document_id, "on_shelf": True}

    def remove_from_shelf(self, user_id, document_id):
        self._ensure_leaderboards()
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            if not connection.execute("DELETE FROM bookshelf WHERE user_id=? AND document_id=?", (user_id, document_id)).rowcount:
                raise NotFound("Book is not on this account's shelf")
        return {"document_id": document_id, "on_shelf": False}

    def is_on_shelf(self, user_id, document_id):
        with self._connection() as connection:
            return bool(connection.execute("SELECT 1 FROM bookshelf WHERE user_id=? AND document_id=?", (user_id, document_id)).fetchone())

    def list_bookshelf(self, user_id, limit=20, cursor=None):
        limit, after = self._page(limit, cursor)
        where = " AND (b.added_at<? OR (b.added_at=? AND b.document_id<?))" if after else ""
        arguments = (user_id,) + ((after[0], after[0], after[1]) if after else ()) + (limit + 1,)
        with self._connection() as connection:
            self._require_user(connection, user_id)
            rows = connection.execute("""
                SELECT b.document_id AS id,b.*,d.title,d.format,d.source_path,d.content_version,
                       resumed.id AS resume_document_id,resumed.title AS resume_title,
                       CASE WHEN p.origin!='import' THEN p.progress END AS progress,p.revision,p.position_json,
                       CASE WHEN d.format='folder' THEN COALESCE(r.last_opened_at,f.updated_at)
                            ELSE r.last_opened_at END AS last_opened_at
                FROM bookshelf b JOIN document_refs d ON d.id=b.document_id
                LEFT JOIN folder_resume f ON d.format='folder' AND f.user_id=b.user_id
                    AND f.folder_key=folder_identity(d.library_key,d.source_path)
                LEFT JOIN document_refs resumed ON resumed.id=f.last_document_id
                    AND resumed.library_key=d.library_key
                    AND substr(resumed.source_path,1,length(rtrim(d.source_path,'/'))+1)=rtrim(d.source_path,'/')||'/'
                LEFT JOIN reading_progress p ON p.user_id=b.user_id
                    AND p.document_id=CASE WHEN d.format='folder' THEN resumed.id ELSE b.document_id END
                LEFT JOIN reading_history r ON r.user_id=b.user_id
                    AND r.document_id=CASE WHEN d.format='folder' THEN resumed.id ELSE b.document_id END
                WHERE b.user_id=?""" + where + " ORDER BY b.added_at DESC,b.document_id DESC LIMIT ?", arguments).fetchall()
        def convert(row):
            result = _document_summary(row)
            result["position"] = json.loads(result.pop("position_json")) if result.get("position_json") else None
            return result
        return self._paged(rows, limit, "added_at", convert)

    def import_progress(self, user_id, document_id, position, epoch, content_version="", overwrite=False):
        document = self.get_document(document_id)
        encoded, now = self._position(position, document["format"]), time.time()
        _integer(epoch)
        with self._connection(write=True) as connection:
            self._require_user(connection, user_id)
            settings = self._settings(connection, user_id)
            current = self._get_progress(connection, user_id, document_id)
            if not settings["progress_sync_enabled"] or epoch != settings["progress_epoch"]:
                raise ConflictError("Progress synchronization context expired", current=current)
            if current and not overwrite:
                raise ConflictError("Existing server progress is preserved", current=current)
            if content_version and content_version != document["content_version"]:
                raise ConflictError("Document changed before import", current=current)
            connection.execute("INSERT INTO reading_progress(user_id,document_id,position_json,content_version,revision,origin,imported_at,updated_at) VALUES(?,?,?,?,?,'import',?,?) ON CONFLICT(user_id,document_id) DO UPDATE SET position_json=excluded.position_json,content_version=excluded.content_version,revision=reading_progress.revision+1,writer_id='',writer_seq=0,origin='import',imported_at=excluded.imported_at,updated_at=excluded.updated_at", (user_id, document_id, encoded, document["content_version"], 1, now, now))
            self._cap(connection, "reading_progress", user_id, "updated_at", 1000)
            return self._get_progress(connection, user_id, document_id)

    def cleanup(self):
        self._ensure_shares()
        self._ensure_recommendations()
        self._ensure_login_history()
        self._ensure_leaderboards()
        now, removed = time.time(), {}
        # Bounded batches keep each transaction short; the scheduler is the single caller.
        tasks = [("sessions", "revoked_at IS NOT NULL OR idle_expires_at<=? OR absolute_expires_at<=?", (now, now)), ("search_history", "(status='success' AND completed_at<=?) OR (status!='success' AND created_at<=?)", (now - 90 * DAY, now - DAY)), ("reading_history", "last_opened_at<=?", (now - 180 * DAY,)), ("reading_progress", "updated_at<=? AND NOT " + _shelf_protects_progress("reading_progress"), (now - 365 * DAY,)), ("folder_resume", "updated_at<=? AND NOT " + _shelf_protects_folder("folder_resume"), (now - 365 * DAY,)), ("login_throttle", "expires_at<=?", (now,))]
        tasks.append(("login_history", "created_at<=?", (now - 180 * DAY,)))
        with self._maintenance_lock():
            for table, where, arguments in tasks:
                removed[table] = 0
                while True:
                    with self._connection(write=True) as connection:
                        count = connection.execute("DELETE FROM " + table + " WHERE rowid IN (SELECT rowid FROM " + table + " WHERE " + where + " LIMIT 250)", arguments).rowcount
                    removed[table] += count
                    if count < 250:
                        break
            with self._connection(write=True) as connection:
                removed["document_refs"] = connection.execute("DELETE FROM document_refs WHERE id IN (SELECT d.id FROM document_refs d WHERE last_verified_at<? AND NOT EXISTS(SELECT 1 FROM reading_history r WHERE r.document_id=d.id) AND NOT EXISTS(SELECT 1 FROM reading_progress p WHERE p.document_id=d.id) AND NOT EXISTS(SELECT 1 FROM folder_resume f WHERE f.last_document_id=d.id) AND NOT EXISTS(SELECT 1 FROM bookshelf b WHERE b.document_id=d.id) AND NOT EXISTS(SELECT 1 FROM search_recommendations r WHERE r.document_id=d.id) AND NOT EXISTS(SELECT 1 FROM reading_opens o WHERE o.document_id=d.id) AND NOT EXISTS(SELECT 1 FROM bookshelf_additions a WHERE a.document_id=d.id) AND NOT " + _share_protects_document("d") + " LIMIT 250)", (now - DAY,)).rowcount
        return removed

    def backup(self, path):
        target = os.path.abspath(os.path.expanduser(os.fspath(path)))
        if target == self.path or os.path.exists(target):
            raise ValidationError("Backup destination must be a new file")
        os.makedirs(os.path.dirname(target), mode=0o700, exist_ok=True)
        descriptor = os.open(target, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        os.close(descriptor)
        try:
            with self._connection() as source:
                destination = sqlite3.connect(target)
                try:
                    source.backup(destination, pages=128, sleep=0.05)
                finally:
                    destination.close()
        except BaseException:
            os.unlink(target)
            raise
        return target

    def restore(self, path):
        source_path = os.path.abspath(os.path.expanduser(os.fspath(path)))
        if source_path == self.path or not os.path.isfile(source_path):
            raise ValidationError("A separate existing backup file is required")
        # Operator must stop workers first; the CLI never claims a live restore is safe.
        with self._maintenance_lock():
            source = sqlite3.connect(Path(source_path).as_uri() + "?mode=ro", uri=True)
            try:
                if source.execute("PRAGMA integrity_check").fetchone()[0] != "ok" or source.execute("PRAGMA foreign_key_check").fetchone():
                    raise ValidationError("Backup integrity check failed")
                if source.execute("SELECT MAX(version) FROM schema_migrations").fetchone()[0] != SCHEMA_VERSION:
                    raise SetupRequired("Backup schema does not match this application")
                # Copy into a private staging DB, invalidate all restored credentials and
                # contexts, then atomically replace only after every check succeeds.
                staging = self.path + ".restore-" + _id()
                descriptor = os.open(staging, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                os.close(descriptor)
                destination = sqlite3.connect(staging)
                try:
                    source.backup(destination)
                    destination.execute("PRAGMA journal_mode=DELETE")
                    destination.execute("DELETE FROM sessions")
                    destination.execute("DELETE FROM search_history WHERE status!='success'")
                    destination.execute("UPDATE users SET auth_version=auth_version+1")
                    # Random epoch shift prevents matching post-backup contexts as well.
                    shift = secrets.randbelow(2**40) + 2**40
                    destination.execute("UPDATE user_settings SET search_epoch=search_epoch+?,reading_epoch=reading_epoch+?,progress_epoch=progress_epoch+?", (shift, shift, shift))
                    destination.commit()
                finally:
                    destination.close()
                for suffix in ("-wal", "-shm", "-journal"):
                    with contextlib.suppress(FileNotFoundError):
                        os.unlink(self.path + suffix)
                os.replace(staging, self.path)
                self._shares_initialized = False
                self._recommendations_initialized = False
                self._login_history_initialized = False
                self._activation_codes_initialized = False
                self._leaderboards_initialized = False
            except sqlite3.DatabaseError as exc:
                raise ValidationError("Backup is not a valid application database") from exc
            finally:
                source.close()
                if 'staging' in locals():
                    with contextlib.suppress(FileNotFoundError):
                        os.unlink(staging)
        return {"restored": True, "sessions_revoked": True}
