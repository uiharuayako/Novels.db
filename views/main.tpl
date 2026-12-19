%include("header", title="")
%from urllib.parse import urlencode
%home = app_url('/')
%books = today['items']
<main id="main-content" class="app-main app-home" tabindex="-1">
  <header class="app-home-heading">
    <div>
      <h1>今天读点什么？</h1>
      <small title="东八区每天凌晨 4 点换日">今日已有 {{today['reader_count']}} 人阅读</small>
    </div>
    <a class="app-text-link" href="{{app_url('/bookshelf')}}">
      {{!nav_icons['shelf']}}我的书架
    </a>
  </header>
  %include("search", query=query, dirs=dirs, sorts=sorts, config=config)
  <section id="daily-recommendations" aria-labelledby="daily-recommendations-heading">
    <div class="app-section-heading">
      <h2 id="daily-recommendations-heading">每日推荐</h2>
      <time datetime="{{today['date']}}">{{today['date']}}</time>
      <a class="app-text-link" href="{{leaderboard_url}}">七日榜 <span aria-hidden="true">↗</span></a>
    </div>
    %if today['notice']:
    <p class="account-notice" role="status">{{today['notice']}}</p>
    %end
    %if books:
    <div class="app-recommendation-tools">
      <div class="app-source-filters" role="group" aria-label="推荐来源" hidden>
        %for source, label in [('all', '全部'), ('random', '随机推荐'), ('search', '搜索推荐'), ('leaderboard', '排行榜推荐')]:
        <button type="button" id="{{source}}-recommendations" data-source="{{source}}" aria-pressed="{{'true' if source == 'all' else 'false'}}" aria-controls="today-books">
          {{label}}
          %if source == 'all':
          <span class="app-section-count">{{len(books)}}</span>
          %end
        </button>
        %end
      </div>
      <form method="post" action="{{app_url('/recommendations/random')}}" class="app-random-refresh" hidden>
        <input type="hidden" name="csrf" value="{{account_csrf()}}">
        <button type="submit" class="app-text-link app-recommendation-refresh">换一批</button>
      </form>
      %if recommendation_refresh:
      <form method="get" action="{{home}}#daily-recommendations" class="app-recommendation-refresh-form">
        <button type="submit" name="refresh" value="{{recommendation_refresh}}" class="app-text-link app-recommendation-refresh" title="从 {{today['search_count']}} 本候选中重新抽取">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20 7v5h-5M4 17v-5h5m-4-4a8 8 0 0 1 13-2l2 2M4 16l2 2a8 8 0 0 0 13-2"/></svg>换一批搜索推荐
        </button>
      </form>
      %end
    </div>
    <div id="today-books" class="app-recommendation-grid" data-home="{{home}}">
      %for item in books:
      %sources = item['sources']
      %title = item['title'] or '未命名文档'
      %reader_url = app_url('/reader') + '?' + urlencode({'document_id': item['document_id'], 'return_to': home})
      %saved = item['on_recommendation']
      <article class="app-recommendation-card" data-document-id="{{item['document_id']}}" data-primary="{{item['primary_source']}}"
        %for source, position in sources.items():
        data-{{source}}="{{position}}"
        %end
      >
        <div class="app-book-cover" aria-hidden="true">
          <span>{{item['format'].upper()}}</span>
          {{!nav_icons['hills']}}
        </div>
        <div class="app-recommendation-body">
          <div class="app-recommendation-origin">
            %if 'random' in sources:
            <span>随机推荐</span>
            %end
            %if 'search' in sources:
            <span>搜索推荐</span>
            %end
            %if 'leaderboard' in sources:
            <span>七日榜 #{{sources['leaderboard']}}</span>
            %end
          </div>
          <h3><a href="{{reader_url}}" title="{{title}}"><span>{{title}}</span></a></h3>
          <div class="app-recommendation-meta">
            <span class="app-sr-only">{{item['format'].upper()}}</span>
            %if item['folder_name']:
            <span class="app-folder-name" title="{{item['folder_name']}}">{{item['folder_name']}}</span>
            %end
            %if 'search' in sources:
            <span class="app-recommendation-source" title="{{item['source_query'] or '手动加入'}}">{{'“' + item['source_query'] + '”' if item['source_query'] else '手动加入'}}</span>
            %end
            %if 'leaderboard' in sources:
            <span class="app-recommendation-reads">{{item['reads']}} 次阅读</span>
            %end
          </div>
        </div>
        <div class="app-recommendation-actions">
          <span aria-hidden="true">阅读 <span>→</span></span>
          %if saved is not None:
          %action = '移出搜索推荐' if saved else '加入搜索推荐'
          <form method="post" action="{{app_url('/recommendations/remove' if saved else '/recommendations/add')}}">
            <input type="hidden" name="csrf" value="{{account_csrf()}}">
            <input type="hidden" name="document_id" value="{{item['document_id']}}">
            %if not saved:
            <input type="hidden" name="handle" value="{{item['recommendation_handle']}}">
            %end
            <input type="hidden" name="next" value="{{home}}#daily-recommendations">
            <button type="submit" class="app-recommendation-toggle" aria-pressed="{{'true' if saved else 'false'}}" aria-label="{{action}}：{{title}}" title="{{action}}">
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="{{'M5 12h14' if saved else 'M5 12h14M12 5v14'}}"/></svg>{{action}}
            </button>
          </form>
          %end
        </div>
      </article>
      %end
    </div>
    <p class="app-recommendation-empty" role="status" hidden></p>
    %elif not today['notice']:
    <p class="app-recommendation-empty">文库中还没有可推荐的书。</p>
    %end
  </section>
  <footer class="app-home-footer"><span>Novels.db · Powered by Recoll</span><a href="{{app_url('/account')}}">阅读偏好</a></footer>
</main>
%include("footer")
