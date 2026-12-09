%include('header', title=' / 排行榜')
<main id="main-content" tabindex="-1" class="app-main leaderboard">
  <header class="app-hero"><h1>排行榜</h1></header>
  <div class="leaderboard-filters">
    <nav aria-label="榜单类型">
    %for label, url, selected in kinds:
      <a class="app-button {{'' if selected else 'app-button-secondary'}}" href="{{url}}" aria-current="{{'page' if selected else 'false'}}">{{label}}</a>
    %end
    </nav>
    <nav aria-label="统计时段">
    %for label, url, selected in periods:
      <a class="app-button {{'' if selected else 'app-button-secondary'}}" href="{{url}}" aria-current="{{'page' if selected else 'false'}}">{{label}}</a>
    %end
    </nav>
  </div>
  %if rows:
  <ol class="leaderboard-list" aria-label="阅读次数排名">
    %for row in rows:
    <li>
      <div class="leaderboard-row">
        <a href="{{row['url']}}">
          <strong>{{row['name']}}</strong>
          %if row['location']:
          <small>{{row['location']}}</small>
          %end
        </a>
        <span class="leaderboard-count">{{row['reads']}} 次</span>
      </div>
    </li>
    %end
  </ol>
  %else:
  <p class="leaderboard-empty">这个时段还没有阅读记录。</p>
  %end
</main>
%include('footer')
