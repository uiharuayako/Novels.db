<!DOCTYPE html>
<html lang="zh-CN">
<head>
    <meta charset="utf-8">
    <title>Novels.db{{title}}</title>
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <link rel="stylesheet" href="{{app_url('/static/style.css')}}?v=reader-mobile-4">
    <link rel="stylesheet" href="{{app_url('/static/accounts.css')}}?v=novels-db-2">
    <link rel="stylesheet" href="{{app_url('/static/app-ui.css')}}?v=sidebar-1">
    <script src="{{app_url('/static/jquery.js')}}"></script>
    <script src="{{app_url('/static/extra.js')}}?v=history-dates-1"></script>
    <script src="{{app_url('/static/jdpicker.js')}}"></script>
    <link rel="stylesheet" href="{{app_url('/static/jdpicker.css')}}">
    <link rel="icon" type="image/svg+xml" href="{{app_url('/static/novels-db.svg')}}">
    <link rel="search" type="application/opensearchdescription+xml" title="Novels.db" href="{{app_url('/osd.xml')}}">
    <script id="recoll-account-data" type="application/json">{{!account_context()}}</script>
    <script defer src="{{app_url('/static/accounts.js')}}?v=history-scope-1"></script>
    <script defer src="{{app_url('/static/app-ui.js')}}?v=sidebar-1"></script>
</head>
<body>
%if not get('reader', False):
<a class="app-skip-link" href="#main-content">跳到主要内容</a>
%user = None if get('shared', False) else account_user()
%if user:
%import bottle
%current_path = bottle.request.path
%display_name = user.get('display_name') or user.get('username')
<header class="app-sidebar">
  <details class="app-sidebar-disclosure">
    <summary class="app-sidebar-toggle" aria-label="站点导航" title="站点导航"><svg viewBox="0 0 24 24" aria-hidden="true"><rect x="3" y="4" width="18" height="16" rx="2"/><path d="M9 4v16"/></svg></summary>
    <div class="app-sidebar-content">
      <a class="app-brand" href="{{app_url('/')}}" aria-label="Novels.db（ND）首页"><img class="app-brand-mark" src="{{app_url('/static/novels-db.svg')}}" width="36" height="36" alt=""><span>Novels<span class="app-brand-subtitle">.db</span></span></a>
      <nav class="account-nav" aria-label="主要导航">
        <a href="{{app_url('/')}}" aria-current="{{'page' if current_path in ('/', '/results', '/search') else 'false'}}">发现文档</a>
        <a href="{{app_url('/files')}}" aria-current="{{'page' if current_path.startswith('/files') else 'false'}}">文件浏览</a>
        <a href="{{app_url('/leaderboard')}}" aria-current="{{'page' if current_path == '/leaderboard' else 'false'}}">排行榜</a>
        <a href="{{app_url('/character-lookup')}}" aria-current="{{'page' if current_path.startswith('/character-lookup') else 'false'}}">词库速查</a>
        <a href="{{app_url('/bookshelf')}}" aria-current="{{'page' if current_path == '/bookshelf' else 'false'}}">我的书架</a>
        <a href="{{app_url('/history')}}" aria-current="{{'page' if current_path == '/history' else 'false'}}">历史记录</a>
        <a href="{{app_url('/shares')}}" aria-current="{{'page' if current_path.startswith('/shares') else 'false'}}">我的分享</a>
        <a href="https://github.com/uiharuayako/Novels.db/releases">手机 App</a>
      </nav>
      <details class="app-user-menu">
        <summary aria-label="账号菜单：{{display_name}}"><span class="app-avatar" aria-hidden="true">{{display_name[:1].upper()}}</span><span class="app-user-name">{{display_name}}</span><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m7 10 5 5 5-5"/></svg></summary>
        <div class="app-user-dropdown">
          <a href="{{app_url('/account')}}">账号与阅读偏好</a>
          %if user['role'] == 'admin':
          <a href="{{app_url('/admin/users')}}">账号管理</a>
          <a href="{{app_url('/admin/index')}}">Recoll 索引</a>
          %end
          <form method="post" action="{{app_url('/logout')}}"><input type="hidden" name="csrf" value="{{account_csrf()}}"><button type="submit">退出登录</button></form>
        </div>
      </details>
    </div>
  </details>
</header>
%else:
<header class="app-header">
  <div class="app-header-inner">
    <a class="app-brand" href="{{app_url('/')}}" aria-label="Novels.db（ND）首页"><img class="app-brand-mark" src="{{app_url('/static/novels-db.svg')}}" width="36" height="36" alt=""><span>Novels<span class="app-brand-subtitle">.db</span></span></a>
    <span class="app-header-note">{{'分享阅读 · 无需登录' if get('shared', False) else '一处文库，随时阅读'}}</span>
  </div>
</header>
%end
%end
