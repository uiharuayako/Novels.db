%include('header', title=' / 词库速查')
<main id="main-content" tabindex="-1" class="account-page">
  <h1>词库速查</h1>
  <form class="account-form" method="get" action="{{lookup_url()}}">
    <label>作品词库
      <select name="id">
      %for item in libraries:
        <option value="{{item['id']}}" {{'selected' if item['id'] == library['id'] else ''}}>{{item['work']}}（{{'我的词库' if item['owner'] else '预置'}}）</option>
      %end
      </select>
    </label>
    <label>筛选角色<input type="search" name="q" value="{{search}}" maxlength="120" placeholder="输入角色名或别名"></label>
    <div class="account-actions"><button type="submit">查看角色榜</button></div>
  </form>
  <details class="account-card">
    <summary>上传 JSON 词库</summary>
    <p>上传后由服务端预搜索。你上传的词库仅自己可见。</p>
    <p><a href="{{app_url('/character-lookup/example')}}">下载 JSON 示例</a> · 用 <code>terms</code> 指定检索词，支持单字。每个文件一个作品，最大 512 KiB。</p>
    <form class="account-form" method="post" enctype="multipart/form-data" action="{{app_url('/character-lookup/upload')}}">
      <input type="hidden" name="csrf" value="{{account_csrf()}}">
      <label>JSON 文件<input type="file" name="wordlist" accept=".json,application/json" required></label>
      <label>导入方式
        <select name="target">
          <option value="">新建我的词库</option>
          %for item in libraries:
          %if item['owner'] == owner:
          <option value="{{item['id']}}" {{'disabled' if item['status'] in ('queued','running') else ''}}>替换「{{item['work']}}」</option>
          %end
          %end
        </select>
      </label>
      <div class="account-actions"><button type="submit">上传并预搜索</button></div>
    </form>
  </details>
  <p class="account-muted" role="status">
    {{library['work']}} · {{lookup_status[library['status']]}}
    %if library['updated']:
      · 更新于 <time data-utc="{{library['updated']}}">{{library['updated_label']}}</time>
    %end
    %if library['status'] in ('queued', 'running'):
      · <a href="{{lookup_url(id=library['id'], q=search, character=selected['id'] if selected else '', page=page)}}">刷新状态</a>
    %end
  </p>
  %if library['error']:
    <p role="alert">{{library['error']}}</p>
  %end
  %if library['available'] and library['status'] != 'ready':
    <p class="account-muted">当前显示上一次成功构建的结果。</p>
  %end
  %if selected:
    <p><a href="{{lookup_url(id=library['id'], q=search)}}">返回角色榜</a></p>
    <h2>{{selected['name']}} · {{selected['count']}} 个命中文件</h2>
    <p class="account-muted">检索词 {{'、'.join(selected['terms'])}}</p>
    %if not files:
      <p>{{'这一页没有文件。' if page > 1 else '没有命中的文件。'}}</p>
    %end
    <ul class="account-history-list">
    %for item in files:
      <li class="account-card">
        <h3>{{item['name']}}</h3>
        <p class="account-muted" style="overflow-wrap:anywhere">{{item['directory']}}</p>
        <p class="account-muted">命中词 {{'、'.join(item['matched'])}}</p>
        %if item['readable']:
          <div class="account-actions">
            <a class="account-button" href="{{item['open_url']}}">读此文件</a>
            %if item['format'] != 'txt':
            <a class="account-button account-secondary" href="{{item['open_url']}}&amp;mode=folder">读所在文件夹</a>
            %end
          </div>
        %else:
          <p class="account-muted">此格式暂不支持在线阅读。</p>
        %end
      </li>
    %end
    </ul>
    %if page > 1 or more:
      <nav class="account-pagination account-actions" aria-label="命中文件分页">
        %if page > 1:
          <a href="{{lookup_url(id=library['id'], q=search, character=selected['id'], page=page-1)}}">上一页</a>
        %end
        <span>第 {{page}} 页</span>
        %if more:
          <a href="{{lookup_url(id=library['id'], q=search, character=selected['id'], page=page+1)}}">下一页</a>
        %end
      </nav>
    %end
  %elif library['available']:
    <h2>角色榜</h2>
    <p class="account-muted">按命中文件数从高到低。同一角色的多个名称命中同一文件时只计一次。</p>
    %if not characters:
      <p>没有符合筛选条件的角色。</p>
    %end
    <ul class="account-history-list">
    %for item in characters:
      <li class="account-card">
        <h3><a href="{{lookup_url(id=library['id'], q=search, character=item['id'])}}">{{item['name']}}</a> · {{item['count']}} 个文件</h3>
        %if item['terms'] != [item['name']]:
          <div class="account-muted" style="overflow-wrap:anywhere">检索词 {{'、'.join(item['terms'])}}</div>
        %end
      </li>
    %end
    </ul>
  %else:
    <p>首次预搜索完成后，这里会显示角色榜。</p>
  %end
</main>
%include('footer')
