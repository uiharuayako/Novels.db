%include('header', title=' / Recoll 索引')
%state = status['state']
<main id="main-content" tabindex="-1" class="account-page">
  <h1>Recoll 索引</h1>
  <section class="account-card">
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
    <p class="account-muted">任务范围 {{status.get('scope') or '主文库'}} · {{'结束时间' if status.get('finished') else '开始时间'}} <time data-utc="{{timestamp}}">{{timestamp}}</time></p>
    %end
    %if unavailable:
    <p class="account-error" role="alert">{{unavailable}}</p>
    %end
    <form method="post" action="{{app_url('/admin/index')}}" class="account-form">
      <input type="hidden" name="csrf" value="{{account_csrf()}}">
      <label>刷新目录<input name="directory" value="{{directory}}" placeholder="留空刷新主文库"><small>输入目录路径，或从<a href="{{app_url('/files')}}">文件浏览</a>选择。</small></label>
      <label class="account-check"><input type="checkbox" name="clean_missing_directories" value="1" {{'checked' if clean_missing_directories else ''}}>定向刷新时，另外清理主文库中已不存在的目录记录</label>
      <button type="submit" {{'disabled' if unavailable or state == 'running' else ''}}>增量刷新索引</button>
    </form>
  </section>
</main>
%include('footer')
