%include('header', title=' / Recoll 索引')
%state = status['state']
%operation = status.get('operation', 'refresh')
%label = {'initialize': '初始化索引', 'refresh': '增量刷新', 'rescan': '增量刷新', 'delete': '删除索引'}[operation]
%scopes = status.get('scopes', [status['scope']] if 'scope' in status else [])
%busy = state == 'running'
%scope_label = '当前索引' if folder_indexes else '主文库'
<main id="main-content" tabindex="-1" class="account-page">
  <h1>Recoll 索引</h1>
  <section class="account-card">
    %if folder_indexes:
    <form method="get" action="{{app_url('/admin/index')}}" class="account-form">
      <label>选择索引<select name="index">
        <option value="">主文库（排除以下子目录）</option>
        %for root in sorted(folder_indexes):
        <option value="{{root}}" {{'selected' if root == selected else ''}}>{{root}}</option>
        %end
      </select></label>
      <button type="submit">切换索引</button>
    </form>
    %end
    %if busy:
    <p class="account-notice" role="status">正在{{label}}。离开此页面后，任务会继续。</p>
    <script>window.setTimeout(() => window.location.reload(), 4000);</script>
    %elif state == 'succeeded':
    <p class="account-notice" role="status">{{label}}已完成。</p>
    %elif state == 'failed':
    <p class="account-error" role="alert">{{label}}失败{{'（退出码 ' + str(status['returncode']) + '）' if 'returncode' in status else ''}}。{{status.get('error', '请查看服务日志。')}}</p>
    %elif state == 'interrupted':
    <p class="account-error" role="alert">上次{{label}}已中断。</p>
    %end
    %timestamp = status.get('finished', status.get('started'))
    %if timestamp:
    <p class="account-muted">任务范围 {{'定向刷新所选目录' if operation == 'rescan' else '所选目录' if scopes else scope_label}} · {{'结束时间' if status.get('finished') else '开始时间'}} <time data-utc="{{timestamp}}">{{timestamp}}</time></p>
    %if scopes:
    <ul>
      %for scope in scopes:
      <li>{{scope}}</li>
      %end
    </ul>
    %end
    %end
    %if error:
    <p class="account-error" role="alert">{{error}}</p>
    %end
    %if availability['state'] == 'missing':
    <p>{{'当前' if folder_indexes else '主文库'}}索引尚未建立。</p>
    %elif availability['state'] == 'ready':
    <p>{{'当前' if folder_indexes else '主文库'}}索引可用于搜索。</p>
    %end
    %if availability['reason'] and availability['reason'] != error:
    <p class="account-muted">{{availability['reason']}}</p>
    %end
    %if availability['roots']:
    <p>已配置的文库目录</p>
    <ul>
      %for root in availability['roots']:
      <li>{{root}}</li>
      %end
    </ul>
    %end
    %if 'refresh' in availability['operations']:
    <form method="post" action="{{app_url('/admin/index')}}" class="account-form">
      <input type="hidden" name="csrf" value="{{account_csrf()}}">
      <input type="hidden" name="action" value="refresh">
      <input type="hidden" name="index" value="{{selected}}">
      <label>刷新目录<input name="directory" value="{{directory}}"><small>输入目录路径，或从<a href="{{app_url('/files')}}">文件浏览</a>选择。</small></label>
      <label>其他目录<textarea name="directories" rows="3" spellcheck="false">{{directories}}</textarea><small>每行输入一个目录。两个目录栏均留空时，刷新整个{{scope_label}}。</small></label>
      <label class="account-check"><input type="checkbox" name="clean_missing_directories" value="1" {{'checked' if clean_missing_directories else ''}}>定向刷新时，另外清理{{scope_label}}中已不存在的目录记录</label>
      <button type="submit" {{'disabled' if busy else ''}}>增量刷新索引</button>
    </form>
    %end
  </section>
  %if 'initialize' in availability['operations']:
  <section class="account-card">
    <h2>初始化索引</h2>
    <p>允许使用以下文库路径及其子目录。</p>
    <ul>
      %for root in availability['allowed']:
      <li>{{root}}</li>
      %end
    </ul>
    <form method="post" action="{{app_url('/admin/index')}}" class="account-form">
      <input type="hidden" name="csrf" value="{{account_csrf()}}">
      <input type="hidden" name="action" value="initialize">
      <label>索引目录<textarea name="initial_directories" rows="4" required spellcheck="false">{{initial_directories}}</textarea><small>每行输入一个服务器或容器内的文库绝对路径。</small></label>
      <button type="submit" {{'disabled' if busy else ''}}>初始化索引</button>
    </form>
  </section>
  %end
  %if 'delete' in availability['operations']:
  <section class="account-card">
    <h2>删除索引</h2>
    <p>删除主文库的搜索索引后，搜索将暂停，直到重新初始化。小说原文、Recoll 设置和账号数据会保留。</p>
    <form method="post" action="{{app_url('/admin/index')}}" class="account-form">
      <input type="hidden" name="csrf" value="{{account_csrf()}}">
      <input type="hidden" name="action" value="delete">
      <label class="account-check"><input type="checkbox" name="confirm_delete" value="1" required>确认删除主文库索引</label>
      <button type="submit" class="account-danger" {{'disabled' if busy else ''}}>删除索引</button>
    </form>
  </section>
  %end
</main>
%include('footer')
