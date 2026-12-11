%import time
%include('header', title=' / 历史记录')
%labels = {'overview': '概览', 'reading': '最近阅读', 'progress': '阅读进度', 'search': '搜索历史'}
%empty_states = {
%    'reading': ('还没有阅读记录', '打开文档后，最近阅读会出现在这里。'),
%    'progress': ('还没有保存的阅读进度', '保存阅读位置后，就能在这里继续阅读。'),
%    'search': ('还没有搜索记录', '成功的主动搜索会出现在这里。'),
%}
<main id="main-content" tabindex="-1" class="account-page account-history-page">
  <h1>历史记录</h1>
  <nav class="account-tabs" aria-label="历史分类">
  %for name, label in labels.items():
    %path = '/history' if name == 'overview' else '/history?tab=' + name
    <a href="{{app_url(path)}}" aria-current="{{'page' if tab == name else 'false'}}">{{label}}</a>
  %end
    <a href="{{app_url('/bookshelf')}}">书架</a>
  </nav>
  %for kind, records, next_url in sections:
  <section class="account-history-section" aria-labelledby="history-{{kind}}">
    <h2 id="history-{{kind}}">{{labels[kind]}}</h2>
    %if not records['items']:
      %empty_title, empty_text = empty_states[kind]
    <div class="account-empty">
      <h3>{{empty_title}}</h3>
      <p>{{empty_text}}</p>
      <a class="account-button" href="{{app_url('/')}}">去搜索文档</a>
    </div>
    %else:
    <ul class="account-history-list">
      %for item in records['items']:
      <li class="account-card">
      %if kind == 'search':
        %query = item['query']
        %timestamp = item['completed_at']
        %date = time.strftime('%Y-%m-%d %H:%M', time.gmtime(timestamp))
        <h3>{{query.get('query') or '按筛选条件搜索'}}</h3>
        <p class="account-muted"><time data-utc="{{timestamp}}" datetime="{{date.replace(' ', 'T')}}Z">{{date}} UTC</time> · {{item['result_count']}} 个结果</p>
        <dl class="account-filters">
        %for key, label in [('dir', '目录'), ('after', '起始日期'), ('before', '截止日期'), ('sort', '排序')]:
          %if query.get(key):
          <div><dt>{{label}}</dt><dd>{{query[key]}}</dd></div>
          %end
        %end
        </dl>
        <div class="account-actions">
          <form method="post" action="{{app_url('/search')}}"><input type="hidden" name="csrf" value="{{account_csrf()}}">
            <input type="hidden" name="replay_id" value="{{item['id']}}">
            %for key in ('query', 'dir', 'after', 'before', 'sort', 'ascending', 'stem', 'collapsedups'):
              %if key in query:
              <input type="hidden" name="{{key}}" value="{{query[key]}}">
              %end
            %end
            <button type="submit">重新搜索</button>
          </form>
          <form method="post" action="{{app_url('/history/search/delete')}}"><input type="hidden" name="csrf" value="{{account_csrf()}}"><input type="hidden" name="id" value="{{item['id']}}"><input type="hidden" name="return_tab" value="{{tab}}"><button class="account-secondary" type="submit">删除</button></form>
        </div>
      %else:
        %reader_url = app_url('/reader?document_id=' + item['document_id'])
        %timestamp = item['updated_at'] if kind == 'progress' else item['last_opened_at']
        %date = time.strftime('%Y-%m-%d %H:%M', time.gmtime(timestamp))
        %saved = (item['revision'] or 0) > 0
        %progress = item['progress'] if saved else None
        <div class="app-document-meta"><span class="app-format-tag">{{item.get('format', '').upper() or '文档'}}</span><span class="app-folder-name" title="{{item.get('folder_name', '')}}">{{item.get('folder_name', '')}}</span></div>
        <h3><a href="{{reader_url}}">{{item.get('title_snapshot') or item['title'] or '未命名文档'}}</a></h3>
        <p class="account-muted">{{'进度更新于' if kind == 'progress' else '最近打开于'}} <time data-utc="{{timestamp}}" datetime="{{date.replace(' ', 'T')}}Z">{{date}} UTC</time>
        %if progress is None:
          · {{'已保存位置' if saved else '尚未保存位置'}}
        %end
        </p>
        %if progress is not None:
        <div class="app-reading-progress"><progress max="100" value="{{progress}}" aria-label="阅读进度"></progress><span>已读 {{'<1' if 0 < progress <= 0.5 else round(progress)}}%</span></div>
        %end
        <div class="account-actions">
          <a class="account-button" href="{{reader_url}}">继续阅读</a>
          %if kind == 'reading':
          <form method="post" action="{{app_url('/history/reading/delete')}}"><input type="hidden" name="csrf" value="{{account_csrf()}}"><input type="hidden" name="document_id" value="{{item['document_id']}}"><input type="hidden" name="return_tab" value="{{tab}}"><button class="account-secondary" type="submit">移除最近阅读</button></form>
          %end
          <form method="post" action="{{app_url('/history/progress/delete')}}" data-confirm="清除这本文档的阅读进度和目录续读？"><input type="hidden" name="csrf" value="{{account_csrf()}}"><input type="hidden" name="document_id" value="{{item['document_id']}}"><input type="hidden" name="return_tab" value="{{tab}}"><button class="account-secondary" type="submit">清除进度</button></form>
        </div>
      %end
      </li>
      %end
    </ul>
    %end
    %if next_url:
    <nav class="account-pagination" aria-label="历史分页"><a class="account-button account-secondary" href="{{next_url}}">下一页 <span aria-hidden="true">→</span></a></nav>
    %elif tab == 'overview' and records['next_cursor']:
    <p><a href="{{app_url('/history?tab=' + kind)}}">查看全部{{labels[kind]}}</a></p>
    %end
    <details class="account-history-tools">
      <summary>管理{{'搜索' if kind == 'search' else '阅读'}}记录</summary>
      %if kind == 'search':
      <p class="account-muted">仅记录成功的主动搜索。重新搜索会创建新记录，结果可能随文档库更新而改变。</p>
      <form method="post" action="{{app_url('/history/search/delete')}}" data-confirm="清空当前账号全部搜索历史？"><input type="hidden" name="csrf" value="{{account_csrf()}}"><input type="hidden" name="return_tab" value="{{tab}}"><button type="submit" class="account-danger">清空搜索历史</button></form>
      %else:
      <p class="account-muted">清空最近阅读会保留进度。清空全部阅读数据会删除最近阅读、进度和目录续读，书架继续保留。</p>
      <div class="account-actions">
        %if kind == 'reading':
        <form method="post" action="{{app_url('/history/reading/clear')}}" data-confirm="清空最近阅读列表？阅读进度仍会保留。"><input type="hidden" name="csrf" value="{{account_csrf()}}"><input type="hidden" name="return_tab" value="{{tab}}"><button class="account-secondary" type="submit">清空最近阅读</button></form>
        %end
        <form method="post" action="{{app_url('/history/reading/clear')}}" data-confirm="清空全部阅读数据，包括阅读进度和目录续读？"><input type="hidden" name="csrf" value="{{account_csrf()}}"><input type="hidden" name="return_tab" value="{{tab}}"><input type="hidden" name="include_progress" value="1"><button class="account-danger" type="submit">清空全部阅读数据</button></form>
      </div>
      %end
    </details>
  </section>
  %end
  <p class="account-footnote"><a href="{{app_url('/account')}}">管理记录开关与阅读偏好 <span aria-hidden="true">↗</span></a></p>
</main>
%include('footer')
