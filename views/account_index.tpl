%include('header', title=' / Recoll 索引')
%state = status['state']
<main id="main-content" tabindex="-1" class="account-page">
  <h1>Recoll 索引</h1>
  <section class="account-card">
    <p>扫描主文库，索引新增和修改的文件，并清理已移除路径的记录。</p>
    %if state == 'running':
    <p class="account-notice" role="status">正在增量刷新。离开此页面后，扫描会继续。</p>
    <script>window.setTimeout(() => window.location.reload(), 4000);</script>
    %elif state == 'succeeded':
    <p class="account-notice" role="status">增量刷新已完成。</p>
    %elif state == 'failed':
    <p class="account-error" role="alert">增量刷新失败{{'（退出码 ' + str(status['returncode']) + '）' if 'returncode' in status else ''}}。请查看服务日志。</p>
    %elif state == 'interrupted':
    <p class="account-error" role="alert">上次刷新已中断，可以重新启动增量刷新。</p>
    %end
    %timestamp = status.get('finished', status.get('started'))
    %if timestamp:
    <p class="account-muted">{{'结束时间' if status.get('finished') else '开始时间'}} <time data-utc="{{timestamp}}">{{timestamp}}</time></p>
    %end
    %if unavailable:
    <p class="account-error" role="alert">{{unavailable}}</p>
    %end
    <form method="post" action="{{app_url('/admin/index')}}" class="account-actions">
      <input type="hidden" name="csrf" value="{{account_csrf()}}">
      <button type="submit" {{'disabled' if unavailable or state == 'running' else ''}}>增量刷新索引</button>
    </form>
  </section>
</main>
%include('footer')
