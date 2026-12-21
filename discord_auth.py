"""Discord HTTP interactions and OAuth2 for Novels.db."""
import json
import os
import time
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PublicKey


RULES = ('**文库不滥用协议 · 第 1 版**\n'
         '1. 仅供本人正常阅读，不共享、出租或出售账号和登录凭据。\n'
         '2. 不使用脚本批量抓取、镜像文库或高频请求服务，不绕过访问限制。\n'
         '3. 不刷屏、骚扰他人或公开他人隐私。反馈问题请隐去敏感信息。\n'
         '违规可能导致访问权限被暂停。')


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
        self.chat = os.getenv('DISCORD_CHAT_CHANNEL_ID', '')
        self.notice = required('NOTICE_MESSAGE_ID') if self.chat else None
        self.agreed = required('AGREED_ROLE_ID') if self.chat else None
        self.role = required('READER_ROLE_ID')
        self.redirect = required('REDIRECT_URI')
        if not self.redirect.startswith('https://') or not self.redirect.endswith('/auth/discord/callback'):
            raise ValueError('Invalid DISCORD_REDIRECT_URI')
        if self.chat:
            if self.agreed == self.role or self.chat == self.channel:
                raise ValueError('Separate Discord channels and roles required')
        self.site = self.redirect.removesuffix('/auth/discord/callback')
        self.invite = os.getenv('DISCORD_INVITE_URL', '').strip()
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
        if (member and self.role in member['roles'] and not member.get('pending')
                and (not self.chat or self.agreed in member['roles'])):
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

        if self.chat:
            return self.community(store, event)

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

    def community(self, store, event):
        def reply(text, button=None):
            data = dict(content=text, flags=64, allowed_mentions={'parse': []})
            if button:
                data['components'] = [dict(type=1, components=[dict(type=2, **button)])]
            return dict(type=4, data=data)

        member = event.get('member', {})
        if (event.get('application_id') != self.client or event.get('guild_id') != self.guild
                or not member.get('user') or member.get('pending')):
            return reply('请先完成服务器验证。')
        uid, joined = member['user']['id'], member['joined_at']
        channel, action = event['channel_id'], event['id']
        data = event['data']
        start = f'请到 <#{self.channel}> 阅读置顶公告并同意协议。'
        if event['type'] == 3 and channel == self.channel:
            if (data.get('custom_id') == 'novels_rules' and event['message']['id'] == self.notice
                    and event['message'].get('pinned')):
                return reply(RULES, dict(style=3, label='我已阅读并同意', custom_id='agree_' + self.notice))
            if data.get('custom_id') != 'agree_' + self.notice:
                return reply(start)
            try:
                self.grant(uid, member, self.agreed)
            except DiscordUnavailable:
                return reply('未能授予频道权限，请稍后重试或联系管理员。')
            store.agree_discord(uid, self.guild, self.notice, joined, action)
            return reply(f'已同意。请到 <#{self.chat}> 使用 /register 激活，已有文库账号请用 /bind。')
        if event['type'] != 2 or data.get('name') not in ('register', 'bind') or channel != self.chat:
            return reply(start + f' 激活与绑定仅限 <#{self.chat}>。')
        binding = data['name'] == 'bind'
        if self.agreed not in member['roles']:
            return reply(start)
        result = store.discord_command(uid, self.guild, self.notice, joined, action, binding)
        if not result:
            return reply(start)
        try:
            self.grant(uid, member, self.role)
        except DiscordUnavailable:
            return reply('无法授予读者身份组，请重试或联系管理员。')
        if binding:
            return reply('请在网站用目标账号密码登录，再确认 Discord 身份。链接仅限本人，10 分钟有效，请勿转发或在频道输入密码。',
                         dict(style=5, label='登录并绑定或换绑', url=self.site + '/account/discord/connect?t=' + result))
        store.verify_discord(uid, self.guild, self.channel, joined, action)
        return reply('已激活。首次使用 Discord 登录时创建账号。已有账号请先用 /bind。',
                     dict(style=5, label='前往文库', url=self.site + '/login'))

    def grant(self, uid, member, role):
        if role not in member['roles']:
            self.api(f'/guilds/{self.guild}/members/{uid}/roles/{role}', 'PUT', auth=self.bot, timeout=2)

    def publish(self):
        if self.chat:
            for name, description in [('register', '激活本人的 Novels.db 文库访问权限'),
                                      ('bind', '登录文库并绑定或换绑已有账号')]:
                self.api(f'/applications/{self.client}/guilds/{self.guild}/commands', 'POST',
                         dict(type=1, name=name, description=description), auth=self.bot)
            return self.api(f'/channels/{self.channel}/messages/{self.notice}', 'PATCH', {
                'content': f'## 欢迎来到 Novels.db\n{RULES}\n\n**如何开始**\n点击下方按钮阅读并确认协议，解锁闲聊和功能讨论。\n'
                           f'在 <#{self.chat}> 使用 `/register` 激活；已有文库账号请用 `/bind` 绑定或换绑。'
                           '只在文库网站登录，切勿在频道发送密码、验证码或绑定链接。\n'
                           '本频道发布服务通知。机器人将记录 Discord ID、入群时间和协议确认时间。',
                'allowed_mentions': {'parse': []},
                'components': [dict(type=1, components=[dict(type=2, style=1,
                    label='阅读不滥用协议', custom_id='novels_rules')])]}, auth=self.bot)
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
