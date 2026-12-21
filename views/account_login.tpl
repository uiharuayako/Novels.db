%include('header', title=' / 登录')
<main id="main-content" tabindex="-1" class="account-page account-narrow">
  <p class="account-eyebrow">WELCOME TO YOUR LIBRARY</p>
  <h1>登录，继续阅读</h1>
  %if registered:
  <p class="account-notice" role="status">注册成功，请使用新账号登录。</p>
  %end
  %if error:
  <p class="account-error" role="alert">{{error}}</p>
  %end
  %if discord:
  %if discord.chat and '/account/discord/connect?' in next_path:
  <p class="account-notice">请用要绑定的文库账号和密码登录，随后确认 Discord 身份。</p>
  %else:
  <p class="account-actions">
    <a class="account-button discord-login" href="{{device_url if mobile else discord_url}}">{{'在浏览器使用 Discord 登录' if mobile else '使用 Discord 登录'}}</a>
    %if discord.invite:
    <a href="{{discord.invite}}" target="_blank" rel="noopener noreferrer">加入 Discord</a>
    %end
  </p>
  %if mobile:
  <form method="post" action="{{app_url('/login')}}" class="account-form">
    <input type="hidden" name="csrf" value="{{login_csrf}}">
    <input type="hidden" name="next" value="{{next_path}}">
    <label>浏览器授权后，粘贴一次性登录码<input name="discord_code" autocomplete="off" required></label>
    <button type="submit">完成登录</button>
  </form>
  %end
  %end
  %end
  <form method="post" action="{{app_url('/login')}}" class="account-form">
    <input type="hidden" name="csrf" value="{{login_csrf}}">
    <input type="hidden" name="next" value="{{next_path}}">
    <label>用户名<input name="username" autocomplete="username" autocapitalize="none" spellcheck="false" required maxlength="32" autofocus></label>
    <label>密码<input name="password" type="password" autocomplete="current-password" required maxlength="128"></label>
    <label class="account-check"><input name="remember" value="1" type="checkbox">保持登录（最长 30 天）</label>
    <button type="submit">登录 <span aria-hidden="true">→</span></button>
  </form>
  %if registration_enabled:
  <p class="account-footnote">还没有账号？<a href="{{register_url}}">注册账号</a></p>
  %end
</main>
%include('footer')
