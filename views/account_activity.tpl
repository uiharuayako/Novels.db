%include('header', title=' / 活动记录')
<main id="main-content" tabindex="-1" class="account-page">
  %if admin_view:
  <p><a href="{{app_url('/admin/users')}}">← 返回账号管理</a></p>
  <h1>{{target.get('display_name') or target['username']}} 的活动记录</h1>
  <p class="account-muted">@{{target['username']}} · 搜索和阅读记录遵循用户的记录开关及删除操作。</p>
  %base = '/admin/users/' + target['id'] + '/activity'
  <nav class="account-tabs" aria-label="活动分类">
    <a href="{{app_url(base + '?tab=reading')}}" aria-current="{{'page' if kind == 'reading' else 'false'}}">最近阅读</a>
    <a href="{{app_url(base + '?tab=search')}}" aria-current="{{'page' if kind == 'search' else 'false'}}">搜索历史</a>
    <a href="{{app_url(base + '?tab=login')}}" aria-current="{{'page' if kind == 'login' else 'false'}}">登录记录</a>
  </nav>
  %else:
  <p><a href="{{app_url('/account')}}">← 返回个人账号</a></p>
  <h1>登录记录</h1>
  %end
  %if kind == 'login':
  <p class="account-muted">显示成功登录，保留最近 180 天、最多 500 条；终端信息由浏览器提供。升级前的登录记录无法补录。</p>
  %elif kind == 'reading':
  <p class="account-muted">同一文档显示最近一次打开时间；不包含关闭记录期间或已删除的记录。</p>
  %else:
  <p class="account-muted">仅显示保留的成功主动搜索。</p>
  %end
  %if not records['items']:
  <section class="account-empty"><p>暂无记录。</p></section>
  %end
  <ul class="account-history-list">
  %for item in records['items']:
    <li class="account-card">
    %if kind == 'login':
      <h2>成功登录</h2>
      <p>登录时间：<time data-utc="{{item['created_at']}}">{{item['created_at']}}</time></p>
      <p>IP：{{item['address'] or '未知'}}</p>
      <p class="account-device">终端：{{item['device_label'] or '未知浏览器'}}</p>
    %elif kind == 'reading':
      <h2>{{item.get('title_snapshot') or item.get('title') or '未命名文档'}}</h2>
      <p class="account-muted">{{item.get('format', '').upper()}} · {{item.get('folder_name', '')}}</p>
      <p>最近打开：<time data-utc="{{item['last_opened_at']}}">{{item['last_opened_at']}}</time></p>
    %else:
      %query = item.get('query', {})
      <h2>{{query.get('query') or '按筛选条件搜索'}}</h2>
      <p class="account-muted"><time data-utc="{{item['completed_at']}}">{{item['completed_at']}}</time> · {{item.get('result_count', 0)}} 个结果</p>
      <dl class="account-filters">
      %for key, label in [('dir', '目录'), ('after', '起始日期'), ('before', '截止日期'), ('sort', '排序')]:
        %if query.get(key):
        <div><dt>{{label}}</dt><dd>{{query[key]}}</dd></div>
        %end
      %end
      </dl>
    %end
    </li>
  %end
  </ul>
  %if next_url:
  <nav class="account-pagination" aria-label="记录分页"><a class="account-button account-secondary" href="{{next_url}}">下一页 →</a></nav>
  %end
</main>
%include('footer')
