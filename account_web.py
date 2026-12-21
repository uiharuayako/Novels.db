"""Bottle account pages and the common authentication boundary.

The database is injected, so importing this module never initializes a database.
"""
import base64
import functools
import hashlib
import hmac
import ipaddress
import json
import os
from pathlib import Path
import secrets
import sqlite3
import time
from urllib.parse import unquote, urlencode, urlsplit

import bottle

from discord_auth import Discord, DiscordUnavailable
from accounts import DISCORD_ACCESS_REQUIRED, ConflictError, ValidationError


SESSION_COOKIE = 'recoll_session'
LOGIN_CSRF_COOKIE = 'recoll_login_csrf'
REGISTER_CSRF_COOKIE = 'recoll_register_csrf'
FLAGS = ('search_history_enabled', 'reading_history_enabled', 'progress_sync_enabled')

# Inline the same SVGs that Native Shell bundles, without extra HTTP requests.
NAV_ICONS = {icon.stem: icon.read_text(encoding='utf-8').strip()
             for icon in (Path(__file__).parent / 'native-shell' / 'assets').glob('*.svg')}


def current_user():
    return bottle.request.environ.get('recoll.user')


def current_session():
    return bottle.request.environ.get('recoll.session')


def current_settings():
    return bottle.request.environ.get('recoll.settings', {})


def csrf_token():
    return bottle.request.environ.get('recoll.csrf', '')


def app_url(path=''):
    """An application-local URL, including a WSGI SCRIPT_NAME mount."""
    prefix = bottle.request.environ.get('SCRIPT_NAME', '').rstrip('/')
    return prefix + '/' + path.lstrip('/')


def _list_url(path, cursor=None, **params):
    if cursor:
        params['cursor'] = cursor
    return app_url(path) + ('?' + urlencode(params) if params else '')


def _progress_percent(value):
    return '<1%' if 0 < value <= 0.5 else f'{round(value)}%'


SORT_LABELS = {'relevancyrating': '相关程度', 'mtime': '修改时间', 'url': '文件路径',
               'filename': '文件名', 'fbytes': '文件大小', 'author': '作者'}


def _b64(value):
    return base64.urlsafe_b64encode(value).rstrip(b'=').decode('ascii')


def _secret():
    return bottle.request.environ['recoll.store'].secret()


def _encode(payload):
    body = _b64(json.dumps(payload, ensure_ascii=True, separators=(',', ':'), sort_keys=True).encode('utf-8'))
    return body + '.' + _b64(hmac.new(_secret(), body.encode('ascii'), hashlib.sha256).digest())


def _decode(token):
    if not isinstance(token, str) or len(token) > 16384:
        return None
    try:
        body, signature = token.split('.')
        expected = _b64(hmac.new(_secret(), body.encode('ascii'), hashlib.sha256).digest())
        if not hmac.compare_digest(signature, expected):
            return None
        data = json.loads(base64.urlsafe_b64decode(body + '=' * (-len(body) % 4)))
        if not isinstance(data, dict) or not isinstance(data.get('exp'), (int, float)) or data['exp'] <= time.time():
            return None
        return data
    except (ValueError, TypeError, UnicodeError, OverflowError):
        return None


def sign_payload(payload, purpose, ttl=43200):
    user, session = current_user(), current_session()
    if not user or not session:
        raise ValueError('A logged-in session is required')
    return _encode({'payload': payload, 'purpose': purpose, 'user_id': user['id'],
                    'session_id': session['id'], 'exp': int(time.time()) + int(ttl)})


signed_payload = sign_payload


def read_payload(token, purpose):
    data = _decode(token)
    user, session = current_user(), current_session()
    if not data or not user or not session:
        return None
    if data.get('purpose') != purpose or data.get('user_id') != user['id'] or data.get('session_id') != session['id']:
        return None
    return data.get('payload')


def chm_render_session(token, store):
    """Authenticate only a signed CHM resource capability, never an app session."""
    data = _decode(token)
    if not data or data.get('purpose') != 'chm-render':
        return None
    payload = data.get('payload')
    if (not isinstance(payload, dict) or not isinstance(payload.get('document_id'), str)
            or not isinstance(payload.get('channel'), str) or not payload['channel']):
        return None
    session = store.get_resource_session(data.get('session_id'))
    if not session or session['user_id'] != data.get('user_id'):
        return None
    return session


def account_context():
    """JSON safe for a non-executable application/json script element."""
    user, session = current_user(), current_session()
    data = {'user': user, 'sessionId': session.get('id') if session else None,
            'session': {'id': session['id']} if session else None,
            'settings': current_settings(), 'csrf': csrf_token(), 'baseURL': app_url().rstrip('/')}
    return json.dumps(data, ensure_ascii=True, separators=(',', ':')).replace('<', '\\u003c').replace('>', '\\u003e').replace('&', '\\u0026')


account_bootstrap_json = account_context


def render(template, **kwargs):
    return bottle.template(template, **kwargs)


def safe_next(value):
    fallback = app_url()
    if not isinstance(value, str) or not value.startswith('/') or any(ord(c) < 32 or ord(c) == 127 for c in value):
        return fallback
    try:
        parsed = urlsplit(value)
    except ValueError:
        return fallback
    path = unquote(unquote(parsed.path))
    if (parsed.scheme or parsed.netloc or path.startswith('//') or '\\' in value or '\\' in path
            or any(ord(c) < 32 or ord(c) == 127 for c in path)):
        return fallback
    prefix = bottle.request.environ.get('SCRIPT_NAME', '').rstrip('/')
    if prefix and path != prefix and not path.startswith(prefix + '/'):
        return fallback
    # Normalize path traversal before deciding whether it remains inside the mount.
    segments = []
    for segment in path.split('/'):
        if segment == '..':
            if segments:
                segments.pop()
        elif segment not in ('', '.'):
            segments.append(segment)
    normalized = '/' + '/'.join(segments)
    if prefix and normalized != prefix and not normalized.startswith(prefix + '/'):
        return fallback
    return value


def _api_request():
    path = bottle.request.path
    return (path.startswith(('/api/', '/preview/', '/download/', '/staticdoc/'))
            or path in ('/json', '/csv') or 'application/json' in bottle.request.headers.get('Accept', ''))


def _fail(status, code, message):
    if _api_request():
        raise bottle.HTTPResponse(json.dumps({'error': code, 'message': message}), status=status,
                                  headers={'Content-Type': 'application/json; charset=utf-8',
                                           'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff'})
    raise bottle.HTTPResponse(render('account_error', status=status, message=message), status=status,
                              headers={'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store'})


def _proxy_networks():
    values = os.environ.get('RECOLL_WEBUI_TRUSTED_PROXIES', '').replace(',', ' ').split()
    return [ipaddress.ip_network(value, strict=False) for value in values]


def _trusted(address, networks):
    try:
        return any(ipaddress.ip_address(address) in network for network in networks)
    except ValueError:
        return False


def _normalize_proxy_headers(environ, networks, proxy_scheme):
    # Bottle uses these headers for absolute redirects, independently of cookie
    # handling. Accept them only from a configured reverse proxy.
    proto = environ.pop('HTTP_X_FORWARDED_PROTO', '').split(',')[-1].strip().lower()
    host = environ.pop('HTTP_X_FORWARDED_HOST', '').split(',')[-1].strip()
    if _trusted(environ.get('REMOTE_ADDR', ''), networks):
        proto = proto or proxy_scheme
        if proto in ('http', 'https'):
            environ['wsgi.url_scheme'] = proto
        if host:
            environ['HTTP_HOST'] = host


def _request_address(networks):
    address = bottle.request.environ.get('REMOTE_ADDR', '')
    if _trusted(address, networks):
        chain = bottle.request.headers.get('X-Forwarded-For', '').split(',')
        for candidate in reversed(chain):
            candidate = candidate.strip()
            try:
                ipaddress.ip_address(candidate)
            except ValueError:
                continue
            address = candidate
            if not _trusted(address, networks):
                break
    return address


def _cookie_options(networks):
    secure_mode = os.environ.get('RECOLL_WEBUI_COOKIE_SECURE', 'auto').lower()
    scheme = bottle.request.environ.get('wsgi.url_scheme', 'http')
    if _trusted(bottle.request.environ.get('REMOTE_ADDR', ''), networks):
        forwarded = bottle.request.headers.get('X-Forwarded-Proto', '').split(',')[-1].strip().lower()
        if forwarded in ('http', 'https'):
            scheme = forwarded
    secure = scheme == 'https' if secure_mode == 'auto' else secure_mode in ('1', 'true', 'yes', 'on')
    return {'path': app_url(), 'secure': secure, 'httponly': True, 'samesite': 'lax'}


def _body():
    if bottle.request.content_type.split(';')[0].lower() == 'application/json':
        data = bottle.request.json
        if not isinstance(data, dict):
            _fail(400, 'invalid_request', '请求内容必须是 JSON 对象。')
        return data
    return bottle.request.forms


def install(app, store, callbacks=None):
    """Install protected routes. Existing and future routes are protected too."""
    callbacks = callbacks or {}
    discord = Discord() if os.getenv('DISCORD_ENABLED', '').lower() in ('1', 'true', 'yes') else None
    networks = _proxy_networks()
    proxy_scheme = os.environ.get('RECOLL_WEBUI_PROXY_SCHEME', '').strip().lower()
    if proxy_scheme not in ('', 'http', 'https'):
        raise ValueError('RECOLL_WEBUI_PROXY_SCHEME must be http or https')
    for name, helper in {'account_user': current_user, 'account_csrf': csrf_token,
                         'account_settings': current_settings, 'app_url': app_url,
                         'nav_icons': NAV_ICONS,
                         'progress_percent': _progress_percent, 'sort_labels': SORT_LABELS,
                         'account_context': account_context, 'account_bootstrap_json': account_context}.items():
        bottle.BaseTemplate.defaults[name] = helper

    def guarded(function):
        @functools.wraps(function)
        def wrapped(*args, **kwargs):
            try:
                return function(*args, **kwargs)
            except bottle.HTTPResponse:
                raise
            except (sqlite3.Error, OSError):
                _fail(503, 'storage_unavailable', '账号存储暂时不可用，请稍后重试。')
            except Exception as error:
                # Store's public exceptions are deliberately mapped to generic
                # authentication errors, but preserve actionable validation text.
                name = type(error).__name__
                if name == 'AuthenticationError':
                    _fail(400, 'authentication_failed', '密码错误或操作无法完成。')
                if name == 'ValidationError':
                    _fail(400, 'invalid_request', str(error))
                if name == 'ConflictError':
                    _fail(409, 'conflict', str(error))
                if name == 'NotFound':
                    _fail(404, 'not_found', '记录不存在。')
                if name == 'SetupRequired':
                    _fail(503, 'setup_required', '服务尚未完成账号初始化，请联系管理员。')
                raise
        return wrapped

    @app.hook('before_request')
    def authenticate_request():
        env = bottle.request.environ
        _normalize_proxy_headers(env, networks, proxy_scheme)
        env.update({'recoll.store': store, 'recoll.user': None, 'recoll.session': None,
                    'recoll.settings': {}, 'recoll.csrf': ''})
        path = bottle.request.path
        public = path.startswith('/static/') or path == '/osd.xml'
        if public:
            return
        try:
            if not store.initialized():
                _fail(503, 'setup_required', '服务尚未完成账号初始化，请联系管理员。')
            if discord:
                store.ensure_discord()
                if path == '/discord/interactions':
                    return
            # Public shares have their own capability boundary. Even an already
            # logged-in visitor reads them without account data or write access.
            if callbacks.get('public_share_request') and callbacks['public_share_request']():
                return
            token = bottle.request.get_cookie(SESSION_COOKIE)
            session = store.get_session(token) if token else None
            if discord and session and not store.check_discord_session(session['id'], discord):
                session = None
            resource_session = False
            # Opaque CHM frames cannot send SameSite session cookies. Only their
            # narrowly scoped GET/HEAD route can supply a signed resource ticket.
            # An explicitly supplied cookie, including an invalid one, wins.
            if SESSION_COOKIE not in bottle.request.cookies and callbacks.get('chm_resource_session'):
                session = callbacks['chm_resource_session']()
                resource_session = bool(session)
            if session:
                env['recoll.user'], env['recoll.session'] = session['user'], session
                env['recoll.settings'] = session.get('settings', {})
                if not resource_session:
                    env['recoll.csrf'] = _b64(hmac.new(store.secret(), ('csrf:' + str(session['id'])).encode(), hashlib.sha256).digest())
        except bottle.HTTPResponse:
            raise
        except DiscordUnavailable:
            _fail(503, 'discord_unavailable', 'Discord 暂时不可用，请稍后重试。')
        except Exception:
            _fail(503, 'storage_unavailable', '账号存储暂时不可用，请稍后重试。')
        if not session and path not in ('/login', '/register') and not (
                discord and path in ('/auth/discord', '/auth/discord/device', '/auth/discord/callback')):
            if _api_request() or bottle.request.method not in ('GET', 'HEAD'):
                _fail(401, 'authentication_required', '登录已过期，请重新登录。')
            target = app_url(path)
            if bottle.request.query_string:
                target += '?' + bottle.request.query_string
            bottle.redirect(app_url('/login') + '?' + urlencode({'next': target}))
        if session and session['user'].get('must_change_password') and path not in ('/account/password', '/logout', '/api/account'):
            if _api_request() or bottle.request.method not in ('GET', 'HEAD'):
                _fail(403, 'password_change_required', '请先更换初始密码。')
            bottle.redirect(app_url('/account/password'))
        if bottle.request.method not in ('GET', 'HEAD', 'OPTIONS'):
            supplied = bottle.request.headers.get('X-CSRF-Token') or bottle.request.forms.get('csrf', '')
            if path in ('/login', '/register'):
                cookie_name, purpose = ((LOGIN_CSRF_COOKIE, 'login-csrf') if path == '/login'
                                        else (REGISTER_CSRF_COOKIE, 'register-csrf'))
                cookie = bottle.request.get_cookie(cookie_name, '')
                data = _decode(cookie)
                valid = data and data.get('purpose') == purpose and cookie and hmac.compare_digest(str(cookie), str(supplied))
            else:
                valid = csrf_token() and hmac.compare_digest(str(csrf_token()), str(supplied))
            if not valid:
                _fail(403, 'csrf_failed', '页面验证已失效，请刷新后重试。')

    @app.hook('after_request')
    def private_response():
        bottle.response.set_header('X-Content-Type-Options', 'nosniff')
        if not bottle.request.path.startswith('/static/'):
            bottle.response.set_header('Cache-Control', 'no-store')
            bottle.response.set_header('Pragma', 'no-cache')
            bottle.response.set_header('Referrer-Policy',
                                       'no-referrer' if (bottle.request.environ.get('recoll.share')
                                                        or bottle.request.path.startswith(('/s/', '/api/reader/chm-render/')))
                                       else 'same-origin')
            bottle.response.set_header('Vary', 'Cookie')

    def anonymous_csrf(cookie_name, purpose):
        token = _encode({'purpose': purpose, 'nonce': secrets.token_urlsafe(24), 'exp': int(time.time()) + 1800})
        bottle.response.set_cookie(cookie_name, token, max_age=1800, **_cookie_options(networks))
        return token

    def login_page(error='', next_path=None):
        token = anonymous_csrf(LOGIN_CSRF_COOKIE, 'login-csrf')
        target = safe_next(next_path if next_path is not None else bottle.request.query.get('next', ''))
        mobile = 'NovelsDB-Android' in bottle.request.headers.get('User-Agent', '')
        challenge = hashlib.sha256(token.encode()).hexdigest()
        return render('account_login', discord=discord, mobile=mobile,
                      device_url=app_url('/auth/discord/device?challenge=' + challenge),
                      discord_url=app_url('/auth/discord') + '?' + urlencode({'next': target}), error=error, login_csrf=token,
                      next_path=target, register_url=app_url('/register') + '?' + urlencode({'next': target}),
                      registration_enabled=store.registration_settings()['enabled'],
                      registered=bottle.request.query.get('registered') == '1')

    def register_page(error='', next_path=None, username=''):
        registration = store.registration_settings()
        if not registration['enabled']:
            _fail(403, 'registration_closed', '管理员暂未开放注册。')
        target = safe_next(next_path if next_path is not None else bottle.request.query.get('next', ''))
        return render('account_register', error=error, registration=registration,
                      registration_csrf=anonymous_csrf(REGISTER_CSRF_COOKIE, 'register-csrf'),
                      next_path=target, username=username,
                      login_url=app_url('/login') + '?' + urlencode({'next': target}))

    if discord:
        @app.post('/discord/interactions')
        @guarded
        def interactions():
            result = discord.interaction(store, bottle.request.headers, bottle.request.body.read())
            if not result:
                bottle.abort(401)
            return result

        @app.get('/account/discord/connect')
        @guarded
        def connect_discord():
            if not discord.chat:
                bottle.abort(404)
            ticket = bottle.request.query.get('t', '')
            try:
                uid = store.discord_binding(ticket, current_session()['id'])
            except ValidationError as error:
                return render('discord_connect', ticket=ticket, uid=None, error=str(error))
            return render('discord_connect', ticket=ticket, uid=uid, error='')

        @app.get('/auth/discord/device')
        @app.get('/auth/discord')
        @app.post('/account/discord/bind')
        @guarded
        def discord_start():
            bind = bottle.request.method == 'POST'
            device = bottle.request.path == '/auth/discord/device'
            challenge = bottle.request.query.get('challenge', '') if device else None
            if device and (len(challenge) != 64 or any(c not in '0123456789abcdef' for c in challenge)):
                bottle.abort(400)
            if current_session() and not bind and not device:
                bottle.redirect(app_url('/account'))
            ticket = bottle.request.forms.get('ticket', '') if bind and discord.chat else None
            if bind and discord.chat:
                store.discord_binding(ticket, current_session()['id'])
            state = secrets.token_urlsafe(32)
            cookie = _encode(dict(purpose='discord', state=state, ticket=ticket, exp=time.time() + 600,
                                  session=(current_session() or {}).get('id'), bind=bind, challenge=challenge,
                                  target=safe_next(bottle.request.query.get('next', ''))))
            bottle.response.set_cookie('discord_state', cookie, max_age=600, **_cookie_options(networks))
            bottle.redirect(discord.authorize(state))

        @app.get('/auth/discord/callback')
        @guarded
        def discord_callback():
            data = _decode(bottle.request.get_cookie('discord_state'))
            bottle.response.delete_cookie('discord_state', **_cookie_options(networks))
            query = bottle.request.query
            if (not data or data.get('purpose') != 'discord' or not query.get('code')
                    or data['session'] != (current_session() or {}).get('id')
                    or not hmac.compare_digest(data['state'].encode(), query.get('state', '').encode())):
                _fail(400, 'discord_state', '授权取消或已过期，请重新发起。')
            try:
                user = discord.identity(query['code'])
                joined = discord.membership(user['id'])
                if not joined:
                    raise ValidationError(DISCORD_ACCESS_REQUIRED)
                token = store.discord_login(user['id'], discord.guild, discord.channel, joined,
                    user.get('global_name') or user['username'], _request_address(networks),
                    bottle.request.headers.get('User-Agent', ''), current_user()['id'] if data['bind'] else None,
                    data['challenge'], data.get('ticket'), discord.notice, data['session'])
            except DiscordUnavailable:
                _fail(503, 'discord_unavailable', 'Discord 授权失败，请稍后重新登录。')
            except ValidationError as error:
                bottle.response.status = 403
                if data['bind'] and discord.chat:
                    return render('discord_connect', ticket='', uid=None, error=str(error))
                return login_page(str(error), data['target'])
            if data['challenge']:
                return render('discord_device', code=token)
            if data['bind']:
                bottle.redirect(app_url('/account?discord=linked'))
            bottle.response.set_cookie(SESSION_COOKIE, token, **_cookie_options(networks))
            bottle.redirect(safe_next(data['target']))

        @app.post('/account/discord/unlink')
        @guarded
        def discord_unlink():
            store.unlink_discord(current_user()['id'])
            bottle.redirect(app_url('/account'))

    @app.get('/login')
    @guarded
    def login():
        if current_user():
            bottle.redirect(safe_next(bottle.request.query.get('next', '')))
        return login_page()

    @app.post('/login')
    @guarded
    def login_submit():
        target = safe_next(bottle.request.forms.get('next', ''))
        if discord and 'discord_code' in bottle.request.forms:
            challenge = hashlib.sha256(bottle.request.forms['csrf'].encode()).hexdigest()
            token = store.redeem_discord(challenge, bottle.request.forms['discord_code'].strip())
            if not token or not store.get_session(token):
                _fail(403, 'invalid_code', '登录码已过期或与本页面不匹配，请重新授权。')
            bottle.response.set_cookie(SESSION_COOKIE, token, **_cookie_options(networks))
            bottle.redirect(target)
        try:
            token, session = store.authenticate(bottle.request.forms.getunicode('username', ''),
                                               bottle.request.forms.getunicode('password', ''),
                                               address=_request_address(networks),
                                               device_label=bottle.request.headers.get('User-Agent', '')[:200],
                                               remember=bottle.request.forms.get('remember') == '1')
        except Exception as error:
            if type(error).__name__ != 'AuthenticationError':
                raise
            bottle.response.status = 401
            return login_page('用户名或密码错误，或尝试过于频繁，请稍后重试。', target)
        old_session = current_session()
        if old_session:
            store.revoke_session(old_session['user_id'], old_session['id'])
        options = _cookie_options(networks)
        if bottle.request.forms.get('remember') == '1':
            options['max_age'] = 30 * 86400
        bottle.response.set_cookie(SESSION_COOKIE, token, **options)
        bottle.response.delete_cookie(LOGIN_CSRF_COOKIE, **_cookie_options(networks))
        bottle.redirect(app_url('/account/password') if session['user'].get('must_change_password') else target)

    @app.get('/register')
    @guarded
    def register():
        if current_user():
            bottle.redirect(safe_next(bottle.request.query.get('next', '')))
        return register_page()

    @app.post('/register')
    @guarded
    def register_submit():
        values = bottle.request.forms
        target = safe_next(values.get('next', ''))
        if current_user():
            bottle.redirect(target)
        username = values.getunicode('username', '')
        try:
            store.register_user(username, values.getunicode('password', ''),
                                activation_code=values.getunicode('activation_code', ''),
                                address=_request_address(networks))
        except Exception as error:
            name = type(error).__name__
            if name == 'RegistrationClosed':
                _fail(403, 'registration_closed', '管理员暂未开放注册。')
            if name == 'RegistrationThrottled':
                bottle.response.status = 429
                return register_page('注册尝试过于频繁，请稍后重试。', target, username)
            messages = {'RegistrationError': (400, '激活码无效或名额已用完，请联系管理员获取有效激活码。'),
                        'ValidationError': (400, '用户名需为 3–32 位英文字母、数字或 . _ -，密码需为 8–128 个字符，且至少包含字母、数字、符号中的两类。'),
                        'ConflictError': (409, '用户名已被使用，请换一个用户名。')}
            if name not in messages:
                raise
            bottle.response.status, message = messages[name]
            return register_page(message, target, username)
        bottle.response.delete_cookie(REGISTER_CSRF_COOKIE, **_cookie_options(networks))
        bottle.redirect(app_url('/login') + '?' + urlencode({'registered': '1', 'next': target}))

    @app.post('/logout')
    @guarded
    def logout():
        store.revoke_session(current_user()['id'], current_session()['id'])
        bottle.response.delete_cookie(SESSION_COOKIE, **_cookie_options(networks))
        return render('account_signed_out', reason='你已退出登录。', action='logout')

    @app.get('/account')
    @guarded
    def account():
        return render('account_profile', discord=discord,
                      mobile='NovelsDB-Android' in bottle.request.headers.get('User-Agent', ''),
                      link=store.discord_link(current_user()['id']) if discord else None, user=current_user(), settings=current_settings(),
                      sessions=store.list_sessions(current_user()['id']), session=current_session(),
                      saved=bottle.request.query.get('saved') == '1')

    @app.get('/account/logins')
    @guarded
    def account_logins():
        records = store.list_logins(current_user()['id'], cursor=bottle.request.query.get('cursor') or None)
        return render('account_activity', target=current_user(), kind='login', records=records, admin_view=False,
                      next_url=app_url('/account/logins?') + urlencode({'cursor': records['next_cursor']}) if records.get('next_cursor') else '')

    @app.get('/account/password')
    def password():
        return render('account_password', forced=bool(current_user().get('must_change_password')))

    @app.post('/account/password')
    @guarded
    def password_submit():
        values = bottle.request.forms
        if values.getunicode('password') != values.getunicode('password_confirm'):
            _fail(400, 'password_mismatch', '两次输入的新密码不一致。')
        store.change_password(current_user()['id'], values.getunicode('old_password', ''), values.getunicode('password', ''))
        bottle.response.delete_cookie(SESSION_COOKIE, **_cookie_options(networks))
        return render('account_signed_out', reason='密码已更改，请使用新密码重新登录。', action='logout')

    @app.post('/account/sessions/revoke')
    @guarded
    def revoke():
        session_id = bottle.request.forms.get('session_id') or None
        store.revoke_session(current_user()['id'], session_id)
        if session_id is None or session_id == str(current_session()['id']):
            bottle.response.delete_cookie(SESSION_COOKIE, **_cookie_options(networks))
            return render('account_signed_out', reason='登录会话已撤销，请重新登录。', action='logout')
        bottle.redirect(app_url('/account'))

    @app.post('/account/preferences')
    @guarded
    def preferences():
        flags = {key: bottle.request.forms.get(key) == '1' for key in FLAGS}
        store.save_settings(current_user()['id'], flags=flags)
        bottle.redirect(app_url('/account?saved=1'))

    @app.get('/api/account')
    def account_api():
        return json.loads(account_context())

    @app.post('/api/account/preferences')
    @guarded
    def preferences_api():
        data = _body()
        values = data.get('preferences', data)
        reader_preferences = {'reader_theme', 'reader_font_family', 'reader_line_height',
                              'reader_paragraph_spacing', 'reader_content_width', 'reader_text_align',
                              'reader_indent', 'reader_preserve_publisher'}
        if not isinstance(values, dict) or any(key not in reader_preferences for key in values):
            _fail(400, 'invalid_request', '此接口仅支持阅读设置。')
        result = store.save_settings(current_user()['id'], preferences=values)
        return {'settings': result}

    @app.post('/api/account/import')
    @guarded
    def import_api():
        callback = callbacks.get('legacy_import')
        if not callback:
            _fail(404, 'not_found', '此服务尚未启用旧数据导入。')
        return callback(_body())

    def admin_user():
        if current_user().get('role') != 'admin':
            _fail(403, 'forbidden', '需要管理员权限。')
        return current_user()['id']

    def admin_page_params():
        page = bottle.request.query.get('page', 1, type=int)
        return {'page': page} if page > 1 else {}

    @app.get('/admin/users')
    @guarded
    def admin():
        actor = admin_user()
        query = bottle.request.query
        return render('account_admin', users=store.user_page(**admin_page_params()), saved=query.get('saved') == '1',
                      registration=store.registration_settings(), codes=store.list_activation_codes(actor),
                      registration_saved=query.get('registration_saved') == '1', code_change=query.get('code'))

    if 'index_refresh' in callbacks:
        from index_refresh import RefreshUnavailable

        def render_index(refresh, directory='', directories='', initial_directories='', cleanup=False, error=None):
            return render('account_index', status=refresh.status(), availability=refresh.availability(),
                          folder_indexes=refresh.folder_indexes, selected=refresh.selected,
                          directory=directory, directories=directories, initial_directories=initial_directories,
                          clean_missing_directories=cleanup, error=error)

        @app.get('/admin/index')
        @guarded
        def index_page():
            admin_user()
            directory = bottle.request.query.getunicode('directory', '')
            refresh = callbacks['index_refresh'](bottle.request.query.getunicode('index', ''), directory)
            return render_index(refresh, directory=directory)

        @app.post('/admin/index')
        @guarded
        def index_submit():
            admin_user()
            forms = bottle.request.forms
            refresh = callbacks['index_refresh'](forms.getunicode('index', ''))
            operation = forms.get('action', 'refresh')
            directory = forms.getunicode('directory', '')
            directories = forms.getunicode('directories', '')
            initial_directories = forms.getunicode('initial_directories', '')
            cleanup = forms.get('clean_missing_directories') == '1'
            selection = initial_directories if operation == 'initialize' else '\n'.join((directory, directories))
            try:
                refresh.start(operation, selection, cleanup, confirmed=forms.get('confirm_delete') == '1')
            except (ValidationError, ConflictError, RefreshUnavailable) as error:
                bottle.response.status = {ValidationError: 400, ConflictError: 409, RefreshUnavailable: 503}[type(error)]
                return render_index(refresh, directory, directories, initial_directories, cleanup, error=str(error))
            params = {'index': refresh.selected} if refresh.selected else {}
            bottle.redirect(_list_url('/admin/index', **params), 303)

    @app.get('/admin/users/<target_id>/activity')
    @guarded
    def admin_activity(target_id):
        admin_user()
        target = store.get_user(target_id)
        kind = bottle.request.query.get('tab', 'reading')
        if kind not in ('reading', 'search', 'login'):
            kind = 'reading'
        cursor = bottle.request.query.get('cursor') or None
        records = {'reading': store.list_readings, 'search': store.list_searches, 'login': store.list_logins}[kind](target_id, cursor=cursor)

        def activity_url(tab, cursor=None):
            return _list_url('/admin/users/' + target_id + '/activity', cursor, tab=tab, **admin_page_params())

        return render('account_activity', target=target, kind=kind, records=records, admin_view=True,
                      users_url=_list_url('/admin/users', **admin_page_params()), activity_url=activity_url,
                      next_url=activity_url(kind, records['next_cursor']) if records.get('next_cursor') else '')

    @app.post('/admin/registration')
    @guarded
    def registration_settings_submit():
        actor = admin_user()
        values = bottle.request.forms
        try:
            store.configure_registration(actor, enabled=values.get('enabled') == '1',
                                         activation_required=values.get('activation_required') == '1',
                                         activation_code=values.getunicode('activation_code', ''))
        except ValidationError:
            _fail(400, 'invalid_request', '请先添加有效激活码，再开启激活码注册。')
        bottle.redirect(_list_url('/admin/users', registration_saved=1, **admin_page_params()) + '#registration')

    @app.post('/admin/registration/codes')
    @guarded
    def add_activation_code():
        actor = admin_user()
        values = bottle.request.forms
        limit = values.get('max_accounts', '')
        if not limit.isdecimal() or len(limit) > 16 or int(limit) > 2**53:
            _fail(400, 'invalid_request', '激活账号上限必须为非负整数，0 表示无上限。')
        store.add_activation_code(actor, values.getunicode('activation_code', ''), int(limit))
        bottle.redirect(_list_url('/admin/users', code='added', **admin_page_params()) + '#activation-codes')

    @app.post('/admin/registration/codes/<code_id>/disable')
    @guarded
    def disable_activation_code(code_id):
        store.disable_activation_code(admin_user(), code_id)
        bottle.redirect(_list_url('/admin/users', code='disabled', **admin_page_params()) + '#activation-codes')

    @app.post('/admin/users')
    @guarded
    def create():
        admin_user()
        values = bottle.request.forms
        store.create_user(values.getunicode('username', ''), values.getunicode('password', ''),
                          display_name=values.getunicode('display_name', ''), role=values.get('role', 'member'),
                          must_change_password=True)
        bottle.redirect(app_url('/admin/users?saved=1'))

    @app.post('/admin/users/<target_id>/update')
    @guarded
    def update(target_id):
        actor = admin_user()
        values = bottle.request.forms
        action = values.get('action', '')
        if action not in ('enable', 'disable', 'delete', 'role', 'reset-password'):
            _fail(400, 'invalid_request', '未知的账号操作。')
        store.update_user(actor, target_id, action, role=values.get('role', 'member'),
                          password=values.getunicode('password', ''))
        bottle.redirect(_list_url('/admin/users', saved=1, **admin_page_params()))

    @app.get('/history')
    @guarded
    def history():
        uid = current_user()['id']
        tab = bottle.request.query.get('tab')
        cursor = bottle.request.query.get('cursor') or None
        if tab is None and cursor is None:
            tab = 'overview'
            sections = [('reading', store.list_readings(uid, limit=3), ''),
                        ('search', store.list_searches(uid, limit=3), '')]
            return_url = app_url('/history')
        else:
            if tab in ('saved', 'progress'):
                # Old progress bookmarks still list all saved positions.
                records = store.list_reading_progress(uid, cursor=cursor, without_history=tab == 'saved')
            elif tab == 'reading':
                records = store.list_readings(uid, cursor=cursor)
            else:
                tab = 'search'
                records = store.list_searches(uid, cursor=cursor)
            return_url = _list_url('/history', cursor, tab=tab)
            next_cursor = records['next_cursor']
            sections = [(tab, records, _list_url('/history', next_cursor, tab=tab) if next_cursor else '')]
        has_saved = tab in ('overview', 'reading') and bool(
            store.list_reading_progress(uid, limit=1, without_history=True)['items'])
        populated = {kind for kind, records, _ in sections if records['items']}
        # A folder can remember the last chapter before a page position is saved.
        can_clear_reading = tab in ('overview', 'reading', 'progress', 'saved') and (
            'reading' in populated or 'progress' in populated or 'saved' in populated
            or has_saved or store.has_folder_resume(uid))
        return render('account_history', tab=tab, sections=sections, populated=populated, has_saved=has_saved,
                      can_clear_reading=can_clear_reading, return_url=return_url)

    def redirect_history_change(changed, default_tab, *other_tabs):
        tab = bottle.request.forms.get('return_tab')
        if tab not in ('overview', default_tab, *other_tabs):
            tab = default_tab
        query = {} if tab == 'overview' else {'tab': tab}
        query['changed'] = changed
        bottle.redirect(app_url('/history?') + urlencode(query))

    @app.post('/history/search/delete')
    @guarded
    def delete_search():
        store.delete_search(current_user()['id'], bottle.request.forms.get('id') or None)
        redirect_history_change('search', 'search')

    @app.post('/history/reading/delete')
    @guarded
    def delete_reading():
        doc_id = bottle.request.forms.get('document_id')
        if not doc_id:
            _fail(400, 'invalid_request', '缺少文档标识。')
        store.delete_reading(current_user()['id'], doc_id, clear_progress=False)
        redirect_history_change('reading', 'reading')

    @app.post('/history/progress/delete')
    @guarded
    def delete_progress():
        doc_id = bottle.request.forms.get('document_id')
        if not doc_id:
            _fail(400, 'invalid_request', '缺少文档标识。')
        store.clear_progress(current_user()['id'], doc_id)
        redirect_history_change('progress', 'reading', 'progress', 'saved')

    @app.post('/history/reading/clear')
    @guarded
    def clear_reading():
        clear_all = bottle.request.forms.get('include_progress') == '1'
        store.delete_reading(current_user()['id'], None, clear_progress=clear_all)
        redirect_history_change('reading-all' if clear_all else 'reading', 'reading', 'progress', 'saved')

    @app.get('/bookshelf')
    @guarded
    def bookshelf():
        cursor = bottle.request.query.get('cursor') or None
        records = store.list_bookshelf(current_user()['id'], cursor=cursor)
        return render('account_bookshelf', records=records, return_url=_list_url('/bookshelf', cursor),
                      next_url=_list_url('/bookshelf', records['next_cursor']) if records['next_cursor'] else '')

    @app.post('/bookshelf/remove')
    @guarded
    def remove_from_shelf():
        doc_id = bottle.request.forms.get('document_id')
        if not doc_id:
            _fail(400, 'invalid_request', '缺少文档标识。')
        store.remove_from_shelf(current_user()['id'], doc_id)
        bottle.redirect(app_url('/bookshelf?changed=bookshelf'))

    return {'store': store, 'callbacks': callbacks}
