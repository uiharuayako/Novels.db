%include('header', title=' / 登录')
<main id="main-content" tabindex="-1" class="account-page account-narrow">
  <p class="account-eyebrow">WELCOME TO YOUR LIBRARY</p>
  <h1>登录，继续阅读</h1>
  <p class="account-muted">文档库由所有账号共享。管理员可查看账号保留的搜索、最近阅读和成功登录记录。</p>
  %if registered:
  <p class="account-notice" role="status">注册成功，请使用新账号登录。</p>
  %end
  %if error:
  <p class="account-error" role="alert">{{error}}</p>
  %end
  %if discord:
  %if mobile:
  <p><a class="account-button discord-login" href="{{device_url}}">在浏览器使用 Discord 登录</a></p>
  <form method="post" action="{{app_url('/login')}}" class="account-form">
    <input type="hidden" name="csrf" value="{{login_csrf}}">
    <input type="hidden" name="next" value="{{next_path}}">
    <label>浏览器授权后，粘贴一次性登录码<input name="discord_code" autocomplete="off" required></label>
    <button type="submit">完成登录</button>
  </form>
  %else:
  <p><a class="account-button discord-login" href="{{discord_url}}">使用 Discord 登录</a></p>
  %end
  <p class="account-muted">首次使用请<a href="{{discord.channel_url}}">前往频道开通权限</a>。已有账号请先用密码登录，再到个人账号页绑定。</p>
  %if discord.invite:
  <p><a href="{{discord.invite}}">加入 Discord 服务器</a></p>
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
