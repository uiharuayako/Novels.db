%include('header', title=' / 绑定 Discord')
<main id="main-content" class="account-page account-narrow">
  <h1>绑定 Discord</h1>
  %if error:
  <p class="account-error">{{error}}</p>
  %else:
  <p>将 Discord 用户 <strong>{{uid}}</strong> 绑定到文库账号 <strong>{{account_user()['username']}}</strong>。</p>
  <p>请确认这是你本人发起的 /bind。授权后将替换双方已有的绑定，并注销相关 Discord 会话。两个账号的书架和进度不会合并。解除绑定后可以恢复原 Discord 专属账号。</p>
  <form class="account-form" method="post" action="{{app_url('/account/discord/bind')}}">
    <input type="hidden" name="csrf" value="{{account_csrf()}}">
    <input type="hidden" name="ticket" value="{{ticket}}">
    <button type="submit">确认绑定并验证 Discord 身份</button>
  </form>
  %end
  <p><a href="{{app_url('/account')}}">返回个人账号</a></p>
  <form method="post" action="{{app_url('/logout')}}">
    <input type="hidden" name="csrf" value="{{account_csrf()}}">
    <button type="submit">退出后重新打开绑定链接</button>
  </form>
</main>
%include('footer')
