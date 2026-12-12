%import time
%from urllib.parse import urlencode
%include('header', title=' / 历史记录')
%labels = {'overview': '历史记录', 'reading': '最近阅读', 'saved': '仅保留进度的书', 'progress': '已保存的阅读进度', 'search': '搜索历史'}
%empty = {'reading': '还没有阅读记录', 'saved': '没有单独保留的进度', 'progress': '还没有保存的阅读进度', 'search': '还没有搜索记录'}
%overview = tab == 'overview'
<main id="main-content" tabindex="-1" class="account-page account-history-page">
  <header class="library-heading">
    <h1 id="history-{{tab}}">{{labels[tab]}}</h1>
    %if overview:
    <a href="{{app_url('/account')}}">记录设置</a>
    %else:
    <a href="{{app_url('/history')}}"><span aria-hidden="true">←</span> 历史记录</a>
    %end
  </header>
  %if tab == 'saved':
  <p class="account-muted">这些书已保存位置，没有最近阅读记录。</p>
  %end
  %if overview and not populated and not has_saved:
  <section class="account-empty">
    <h2>还没有历史记录</h2>
    <p>打开过的书和搜索过的内容会显示在这里。</p>
    <a class="account-button" href="{{app_url('/')}}">去发现文档</a>
  </section>
  %else:
  <div class="{{'history-overview' if overview else 'history-detail'}}">
  %for kind, records, next_url in sections:
  <section class="account-history-section" aria-labelledby="history-{{kind}}">
    %if overview:
    <div class="history-section-heading">
      <h2 id="history-{{kind}}">{{labels[kind]}}</h2>
      %if records['next_cursor']:
      <a href="{{app_url('/history?tab=' + kind)}}" aria-label="查看全部{{labels[kind]}}">查看全部 <span aria-hidden="true">→</span></a>
      %end
    </div>
    %end
    %if not records['items']:
    <p class="history-empty">{{empty[kind]}}</p>
    %else:
    <ul class="account-history-list">
      %for item in records['items']:
      %timestamp = item['completed_at'] if kind == 'search' else item['last_opened_at'] if kind == 'reading' else item['updated_at']
      %date = time.strftime('%Y-%m-%d %H:%M', time.gmtime(timestamp))
      <li class="history-item">
      %if kind == 'search':
        %query = item['query']
        %title = query.get('query') or '按筛选条件搜索'
        <div class="history-info">
          <h3>{{title}}</h3>
          <p class="account-muted"><time data-utc="{{timestamp}}" datetime="{{date.replace(' ', 'T')}}Z">{{date}} UTC</time> · {{item['result_count']}} 个结果</p>
          %filters = [('目录', query.get('dir')), ('起始日期', query.get('after')), ('截止日期', query.get('before'))]
          %ascending = str(query.get('ascending')) == '1'
          %if query.get('sort') and (query['sort'] != 'relevancyrating' or ascending):
          %filters.append(('排序', sort_labels.get(query['sort'], query['sort']) + ('升序' if ascending else '降序')))
          %end
          %for label, value in filters:
            %if value and value != '<all>':
          <p class="account-muted">{{label}} · {{value}}</p>
            %end
          %end
        </div>
        <div class="account-actions">
          <form method="post" action="{{app_url('/search')}}"><input type="hidden" name="csrf" value="{{account_csrf()}}">
            <input type="hidden" name="replay_id" value="{{item['id']}}">
            %for key in ('query', 'dir', 'after', 'before', 'sort', 'ascending', 'stem', 'collapsedups'):
              %if key in query:
              <input type="hidden" name="{{key}}" value="{{query[key]}}">
              %end
            %end
            <button type="submit" class="history-action" aria-label="重新搜索" title="重新搜索">
              <span>重新搜索</span>
              {{!nav_icons['search']}}
            </button>
          </form>
          <form method="post" action="{{app_url('/history/search/delete')}}"><input type="hidden" name="csrf" value="{{account_csrf()}}"><input type="hidden" name="id" value="{{item['id']}}"><input type="hidden" name="return_tab" value="{{tab}}"><button class="history-remove" type="submit" aria-label="删除搜索记录「{{title}}」" title="删除这条记录">×</button></form>
        </div>
      %else:
        %title = item.get('title_snapshot') or item['title'] or '未命名文档'
        %reader_url = app_url('/reader?') + urlencode({'document_id': item['document_id'], 'return_to': return_url})
        %saved = (item['revision'] or 0) > 0
        %progress = item['progress'] if saved else None
        <div class="history-info">
          <div class="app-document-meta"><span class="app-format-tag">{{item['format'].upper() or '文档'}}</span><span class="app-folder-name" title="{{item['folder_name']}}">{{item['folder_name']}}</span></div>
          <h3>{{title}}</h3>
          <p class="account-muted"><time data-utc="{{timestamp}}" datetime="{{date.replace(' ', 'T')}}Z" title="{{'最近打开' if kind == 'reading' else '进度更新'}}">{{date}} UTC</time>
          %if progress is None:
            · {{'已保存位置' if saved else '尚未保存位置'}}
          %end
          </p>
          %if progress is not None:
          <div class="app-reading-progress"><progress max="100" value="{{progress}}" aria-label="阅读进度"></progress><span>已读 {{progress_percent(progress)}}</span></div>
          %end
        </div>
        <div class="account-actions">
          %action = '继续阅读' if saved else '打开阅读'
          <a class="account-button history-action" href="{{reader_url}}" aria-label="{{action}}《{{title}}》">{{action}}</a>
          <details class="app-result-more">
            <summary aria-label="《{{title}}》的更多操作" title="更多操作">•••</summary>
            <div class="app-result-menu">
              %if kind == 'reading':
              <form method="post" action="{{app_url('/history/reading/delete')}}"><input type="hidden" name="csrf" value="{{account_csrf()}}"><input type="hidden" name="document_id" value="{{item['document_id']}}"><input type="hidden" name="return_tab" value="{{tab}}"><button type="submit">移除最近阅读</button></form>
              %end
              %if saved or item.get('has_folder_resume'):
              <form method="post" action="{{app_url('/history/progress/delete')}}" data-confirm="清除这本书的阅读进度和目录续读？"><input type="hidden" name="csrf" value="{{account_csrf()}}"><input type="hidden" name="document_id" value="{{item['document_id']}}"><input type="hidden" name="return_tab" value="{{tab}}"><button type="submit" class="account-danger">{{'清除进度' if saved else '清除目录续读'}}</button></form>
              %end
            </div>
          </details>
        </div>
      %end
      </li>
      %end
    </ul>
    %end
    %if kind == 'reading' and has_saved:
    <a class="history-saved" href="{{app_url('/history?tab=saved')}}">查看仅保留进度的书 <span aria-hidden="true">→</span></a>
    %end
    %if next_url:
    <nav class="account-pagination" aria-label="历史分页"><a class="account-button account-secondary" href="{{next_url}}">下一页 <span aria-hidden="true">→</span></a></nav>
    %end
  </section>
  %end
  </div>
  %end
  %if can_clear_reading or 'search' in populated:
  <details class="account-history-tools">
    <summary>管理历史记录</summary>
    %if can_clear_reading:
    <p class="account-muted">清空最近阅读会保留进度。清空全部阅读数据还会删除进度和目录续读，书架收藏会保留。</p>
    %end
    <div class="account-actions">
      %if 'reading' in populated:
      <form method="post" action="{{app_url('/history/reading/clear')}}" data-confirm="清空最近阅读列表？阅读进度仍会保留。"><input type="hidden" name="csrf" value="{{account_csrf()}}"><input type="hidden" name="return_tab" value="{{tab}}"><button class="account-secondary" type="submit">清空最近阅读</button></form>
      %end
      %if 'search' in populated:
      <form method="post" action="{{app_url('/history/search/delete')}}" data-confirm="清空当前账号全部搜索历史？"><input type="hidden" name="csrf" value="{{account_csrf()}}"><input type="hidden" name="return_tab" value="{{tab}}"><button type="submit" class="account-secondary">清空搜索历史</button></form>
      %end
      %if can_clear_reading:
      <form method="post" action="{{app_url('/history/reading/clear')}}" data-confirm="清空全部阅读数据，包括阅读进度和目录续读？"><input type="hidden" name="csrf" value="{{account_csrf()}}"><input type="hidden" name="return_tab" value="{{tab}}"><input type="hidden" name="include_progress" value="1"><button class="account-danger" type="submit">清空全部阅读数据</button></form>
      %end
    </div>
  </details>
  %end
</main>
%include('footer')
