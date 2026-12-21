"""Discord HTTP interactions and OAuth2 for Novels.db."""
import json
import os
import time
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PublicKey


class DiscordUnavailable(Exception):
    pass


class Discord:
    def __init__(self):
        def required(key):
            value = os.environ.get('DISCORD_' + key, '').strip()
            if not value:
                raise ValueError('Missing DISCORD_' + key)
            return value

        self.client = required('CLIENT_ID')
        self.secret = required('CLIENT_SECRET')
        self.bot = 'Bot ' + required('BOT_TOKEN')
        self.key = Ed25519PublicKey.from_public_bytes(bytes.fromhex(required('PUBLIC_KEY')))
        self.guild = required('GUILD_ID')
        self.channel = required('VERIFY_CHANNEL_ID')
        self.role = required('READER_ROLE_ID')
        self.redirect = required('REDIRECT_URI')
        if not self.redirect.startswith('https://') or not self.redirect.endswith('/auth/discord/callback'):
            raise ValueError('Invalid DISCORD_REDIRECT_URI')
        self.channel_url = f'https://discord.com/channels/{self.guild}/{self.channel}'
        self.invite = os.getenv('DISCORD_INVITE_URL', '')
        if self.invite and not self.invite.startswith(('https://discord.gg/', 'https://discord.com/invite/')):
            raise ValueError('Invalid Discord invite')

    def api(self, path, method='GET', data=None, auth=None, timeout=8):
        headers = {'User-Agent': 'DiscordBot (https://github.com/uiharuayako/Novels.db, 1.0)'}
        if auth is not None:
            headers['Authorization'] = auth
        if isinstance(data, dict):
            headers['Content-Type'] = 'application/json'
            data = json.dumps(data).encode()
        request = Request('https://discord.com/api/v10' + path, data, headers, method=method)
        try:
            with urlopen(request, timeout=timeout) as response:
                if response.status != 204:
                    return json.load(response)
        except HTTPError as error:
            if error.code == 404 and method == 'GET' and path.startswith('/guilds/'):
                return None
            raise DiscordUnavailable(f'Discord HTTP {error.code}') from error
        except (OSError, ValueError) as error:
            raise DiscordUnavailable('Discord API unavailable') from error

    def authorize(self, state):
        return 'https://discord.com/oauth2/authorize?' + urlencode(dict(
            client_id=self.client, redirect_uri=self.redirect, response_type='code',
            scope='identify', state=state))

    def identity(self, code):
        body = urlencode(dict(client_id=self.client, client_secret=self.secret,
                              grant_type='authorization_code', code=code, redirect_uri=self.redirect))
        token = self.api('/oauth2/token', 'POST', body.encode())
        return self.api('/users/@me', auth='Bearer ' + token['access_token'])

    def membership(self, uid):
        member = self.api(f'/guilds/{self.guild}/members/{uid}', auth=self.bot)
        if member and self.role in member['roles'] and not member.get('pending'):
            return member['joined_at']

    def interaction(self, store, headers, raw):
        timestamp = headers.get('X-Signature-Timestamp', '')
        try:
            sig = bytes.fromhex(headers.get('X-Signature-Ed25519', ''))
            self.key.verify(sig, timestamp.encode() + raw)
            if abs(time.time() - int(timestamp)) > 300:
                return None
        except (InvalidSignature, ValueError):
            return None
        event = json.loads(raw)
        if event['type'] == 1:
            return {'type': 1}

        def reply(message):
            return {'type': 4, 'data': {'content': message, 'flags': 64}}

        member = event.get('member', {})
        if (event['type'] != 3 or event.get('application_id') != self.client
                or event.get('guild_id') != self.guild or event.get('channel_id') != self.channel
                or event['data'].get('custom_id') != 'novels_open' or member.get('pending')):
            return reply('请在指定频道完成社区验证。')
        uid = member['user']['id']
        if self.role not in member['roles']:
            try:
                self.api(f'/guilds/{self.guild}/members/{uid}/roles/{self.role}', 'PUT',
                         auth=self.bot, timeout=2)
            except DiscordUnavailable:
                return reply('身份组授予失败，请重试或联系管理员检查角色权限。')
        store.verify_discord(uid, self.guild, self.channel, member['joined_at'], event['id'])
        return reply('文库权限已开通。已有账号请先在个人账号页绑定 Discord，新用户可直接登录。')

    def publish(self):
        login = self.redirect.removesuffix('/auth/discord/callback') + '/login'
        return self.api(f'/channels/{self.channel}/messages', 'POST', {
            'content': '**Novels.db · 在线文库**\n首次使用请点击开通。已有账号请先用密码登录，在个人账号页绑定 Discord。',
            'components': [{'type': 1, 'components': [
                {'type': 2, 'style': 3, 'label': '开通文库权限', 'custom_id': 'novels_open'},
                {'type': 2, 'style': 5, 'label': '进入文库', 'url': login}]}]}, auth=self.bot)


if __name__ == '__main__':
    import argparse
    parser = argparse.ArgumentParser()
    parser.add_argument('action', choices=['publish'])
    parser.parse_args()
    print(Discord().publish()['id'])
