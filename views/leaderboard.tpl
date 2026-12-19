%include('header', title=' / 排行榜')
<main id="main-content" tabindex="-1" class="app-main leaderboard">
  <header class="app-hero">
    <h1>小说排行榜</h1>
    <small>{{'统计加入在线书架的次数，本机下载不计入。' if metric == 'favorites' else '统计成功打开小说的次数。'}}</small>
  </header>
  <div class="leaderboard-filters">
    %for group, options in [('榜单类型', metrics), ('统计时段', periods)]:
    <nav aria-label="{{group}}">
    %for label, url, selected in options:
      <a class="app-button {{'' if selected else 'app-button-secondary'}}" href="{{url}}" aria-current="{{'page' if selected else 'false'}}">{{label}}</a>
    %end
    </nav>
    %end
  </div>
  %if rows:
  <ol class="leaderboard-list" aria-label="{{'收藏次数排名' if metric == 'favorites' else '阅读次数排名'}}">
    %for row in rows:
    <li>
      <div class="leaderboard-row">
        <a href="{{row['url']}}">
          <strong>{{row['name']}}</strong>
          %if row['location']:
          <small>{{row['location']}}</small>
          %end
        </a>
        <span class="leaderboard-count">{{row['count']}} 次</span>
      </div>
    </li>
    %end
  </ol>
  %else:
  <p class="leaderboard-empty">这个时段暂无上榜记录。</p>
  %end
</main>
%include('footer')
