%import time
%include('header', title=' / 账号管理')
%page, pages = users['page'], users['pages']
%page_query = '?page=' + str(page) if page > 1 else ''
<main id="main-content" tabindex="-1" class="account-page account-admin">
  <header class="library-heading">
    <h1>账号管理</h1>
    <a href="#registration">注册与激活码 ↓</a>
  </header>
  %if saved:
  <p class="account-notice" role="status">账号操作已完成。角色、状态或密码变更后，该账号需重新登录。</p>
  %end
  <div class="admin-layout">
    <section class="account-card admin-members" aria-labelledby="members-title">
      <h2 id="members-title">账号列表 <small>共 {{users['total']}} 个</small></h2>
      <details class="admin-create">
        <summary>创建账号</summary>
        <form method="post" action="{{app_url('/admin/users')}}" class="account-form">
          <input type="hidden" name="csrf" value="{{account_csrf()}}">
          <label>用户名<input name="username" required pattern="[A-Za-z0-9._\-]{3,32}" maxlength="32" autocomplete="off"><small>3–32 位英文字母、数字或 . _ -，不区分大小写。</small></label>
          <label>显示名称<input name="display_name" maxlength="100"></label>
          <label>角色<select name="role"><option value="member">普通用户</option><option value="admin">管理员</option></select></label>
          <label>初始密码<input type="password" name="password" required minlength="8" maxlength="128" autocomplete="new-password"><small>8–128 个字符，且至少包含字母、数字、符号中的两类，用户首次登录时必须更换。</small></label>
          <button type="submit">创建账号</button>
        </form>
      </details>
      <div class="admin-user-grid admin-columns" aria-hidden="true">
        <span>账号 / 角色</span><span>注册时间 ↓</span><span title="最近 180 天内最后一次成功登录">最近登录时间</span><span>操作</span>
      </div>
      %for user in users['items']:
      %base = '/admin/users/' + user['id']
      %update_url = app_url(base + '/update' + page_query)
      %active = user['status'] == 'active'
      <article class="account-user-row">
        <div class="admin-user-grid">
          <div class="admin-identity">
            <h3>{{user['display_name'] or user['username']}}</h3>
            %if user['display_name']:
            <small>@{{user['username']}}</small>
            %end
            <div class="admin-role">
              <span class="{{'is-active' if active else 'is-disabled'}}">{{'已启用' if active else '已停用'}}</span>
              {{'管理员' if user['role'] == 'admin' else '普通用户'}}
              %if user['must_change_password']:
              <span>待改密</span>
              %end
            </div>
          </div>
          %for label, timestamp in [('注册时间', user['created_at']), ('最近登录', user['last_login_at'])]:
          <div class="admin-time">
            <span>{{label}}</span>
            %if timestamp is not None:
            <time data-utc="{{timestamp}}" datetime="{{time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime(timestamp))}}">{{time.strftime('%Y-%m-%d %H:%M UTC', time.gmtime(timestamp))}}</time>
            %else:
            <span class="account-muted" title="最近 180 天内没有成功登录记录">暂无记录</span>
            %end
          </div>
          %end
        </div>
        <details class="admin-actions">
          <summary aria-label="管理账号 {{user['username']}}">管理</summary>
          <div class="account-actions">
            <a class="account-button account-secondary" href="{{app_url(base + '/activity' + page_query)}}">查看活动记录</a>
            <form method="post" action="{{update_url}}">
              <input type="hidden" name="csrf" value="{{account_csrf()}}">
              <button class="account-secondary" name="action" value="{{'disable' if active else 'enable'}}">{{'停用' if active else '启用'}}</button>
            </form>
            <form method="post" action="{{update_url}}" data-confirm="修改角色将撤销该账号的登录会话，是否继续？">
              <input type="hidden" name="csrf" value="{{account_csrf()}}">
              <input type="hidden" name="role" value="{{'member' if user['role'] == 'admin' else 'admin'}}">
              <button class="account-secondary" name="action" value="role">{{'设为普通用户' if user['role'] == 'admin' else '设为管理员'}}</button>
            </form>
            <form method="post" action="{{update_url}}" data-confirm="永久删除此账号及其个人数据？此操作无法撤销。">
              <input type="hidden" name="csrf" value="{{account_csrf()}}">
              <button class="account-danger" name="action" value="delete">删除账号</button>
            </form>
          </div>
          <details>
            <summary>重置密码</summary>
            <form method="post" action="{{update_url}}" class="account-inline">
              <input type="hidden" name="csrf" value="{{account_csrf()}}">
              <input type="hidden" name="action" value="reset-password">
              <label>一次性初始密码<input type="password" name="password" required minlength="8" maxlength="128" autocomplete="new-password"><small>8–128 个字符，且至少包含字母、数字、符号中的两类。</small></label>
              <button>重置并撤销所有会话</button>
            </form>
          </details>
        </details>
      </article>
      %end
      %if pages > 1:
      <nav class="account-pagination account-actions" aria-label="账号分页">
        %if page > 1:
        <a class="account-button account-secondary" rel="prev" href="{{app_url('/admin/users?page=' + str(page - 1))}}">上一页</a>
        %end
        <span>第 {{page}} / {{pages}} 页</span>
        %if page < pages:
        <a class="account-button account-secondary" rel="next" href="{{app_url('/admin/users?page=' + str(page + 1))}}">下一页</a>
        %end
      </nav>
      %end
    </section>
    <aside id="registration" aria-label="用户注册与激活码">
      <section class="account-card">
        <h2>用户注册</h2>
        %if registration_saved:
        <p class="account-notice" role="status">注册设置已保存。</p>
        %end
        <form method="post" action="{{app_url('/admin/registration' + page_query)}}" class="account-form">
          <input type="hidden" name="csrf" value="{{account_csrf()}}">
          <label class="account-check"><input name="enabled" value="1" type="checkbox" {{'checked' if registration['enabled'] else ''}}>开放用户注册</label>
          <label class="account-check"><input name="activation_required" value="1" type="checkbox" {{'checked' if registration['activation_required'] else ''}}>注册时需要激活码</label>
          <button class="account-secondary">保存注册设置</button>
        </form>
      </section>
      <section class="account-card" id="activation-codes">
        <h2>有效激活码 <small>{{len(codes)}} 个</small></h2>
        %if code_change in ('added', 'disabled'):
        <p class="account-notice" role="status">{{'已添加激活码。' if code_change == 'added' else '已停用激活码。已注册账号不受影响。'}}</p>
        %end
        %if not codes and registration['enabled'] and registration['activation_required']:
        <p class="account-muted">暂无可用激活码。添加新码后，用户才能继续注册。</p>
        %elif not codes:
        <p class="account-muted">暂无可用激活码。启用激活码注册前，请先添加一个。</p>
        %elif not registration['enabled']:
        <p class="account-muted">当前未开放注册。</p>
        %elif not registration['activation_required']:
        <p class="account-muted">当前注册无需激活码，不消耗名额。</p>
        %end
        <ul class="account-list admin-codes">
          %for item in codes:
          <li>
            <div>
              %if item['code'] is None:
              <strong>旧版激活码</strong>
              <small>无上限 · 旧版未保存原文</small>
              %else:
              <code>{{item['code']}}</code>
              <small>已激活 {{item['used_count']}} 个账号 · {{'上限 ' + str(item['max_accounts']) + ' 个' if item['max_accounts'] else '无上限'}}</small>
              %end
            </div>
            <form method="post" action="{{app_url('/admin/registration/codes/' + item['id'] + '/disable' + page_query)}}" data-confirm="停用后，该码将无法用于注册。已注册的账号不受影响。确定停用？">
              <input type="hidden" name="csrf" value="{{account_csrf()}}">
              <button class="account-danger">停用</button>
            </form>
          </li>
          %end
        </ul>
        <form method="post" action="{{app_url('/admin/registration/codes' + page_query)}}" class="account-form admin-code-form">
          <input type="hidden" name="csrf" value="{{account_csrf()}}">
          <label>新激活码<input name="activation_code" required maxlength="128" autocomplete="off" autocapitalize="none" spellcheck="false" placeholder="输入激活码"></label>
          <label>激活账号上限<input name="max_accounts" type="number" min="0" step="1" value="0" required inputmode="numeric"><small>0 表示无上限。达到上限后自动失效。</small></label>
          <button>添加激活码</button>
        </form>
      </section>
    </aside>
  </div>
</main>
%include('footer')
