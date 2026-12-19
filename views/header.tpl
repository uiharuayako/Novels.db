<!DOCTYPE html>
<html lang="zh-CN">
<head>
    <meta charset="utf-8">
    <title>Novels.db{{title}}</title>
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <link rel="stylesheet" href="{{app_url('/static/style.css')}}?v=reader-mobile-4">
    <link rel="stylesheet" href="{{app_url('/static/accounts.css')}}?v=admin-users-nav-2">
    <link rel="stylesheet" href="{{app_url('/static/app-ui.css')}}?v=result-folders-1">
    <script src="{{app_url('/static/jquery.js')}}"></script>
    <script src="{{app_url('/static/extra.js')}}?v=search-filters-2"></script>
    <script src="{{app_url('/static/jdpicker.js')}}"></script>
    <link rel="stylesheet" href="{{app_url('/static/jdpicker.css')}}">
    <link rel="icon" type="image/svg+xml" href="{{app_url('/static/novels-db.svg')}}">
    <link rel="search" type="application/opensearchdescription+xml" title="Novels.db" href="{{app_url('/osd.xml')}}">
    <script id="recoll-account-data" type="application/json">{{!account_context()}}</script>
    <script defer src="{{app_url('/static/accounts.js')}}?v=history-scope-1"></script>
    <script defer src="{{app_url('/static/app-ui.js')}}?v=nav-icons-1"></script>
</head>
<body>
%if not get('reader', False):
<a class="app-skip-link" href="#main-content">跳到主要内容</a>
%user = None if get('shared', False) else account_user()
%if user:
%import bottle
%current_path = bottle.request.path
%display_name = user.get('display_name') or user.get('username')
<%
navigation = [
    ('discover', '发现文档', app_url('/'), current_path in ('/', '/results', '/search')),
    ('files', '文件浏览', app_url('/files'), current_path.startswith('/files')),
    ('leaderboard', '排行榜', app_url('/leaderboard'), current_path == '/leaderboard'),
    ('search', '词库速查', app_url('/character-lookup'), current_path.startswith('/character-lookup')),
    ('shelf', '我的书架', app_url('/bookshelf'), current_path == '/bookshelf'),
    ('history', '历史记录', app_url('/history'), current_path == '/history'),
    ('share', '我的分享', app_url('/shares'), current_path.startswith('/shares')),
    ('phone', '手机 App', 'https://github.com/uiharuayako/Novels.db/releases', False),
]
%>
<header class="app-sidebar">
  <div class="app-sidebar-content">
    <details class="app-sidebar-disclosure">
      <summary class="app-sidebar-toggle" aria-label="站点导航" aria-controls="app-nav" title="站点导航"><svg viewBox="0 0 24 24" aria-hidden="true"><rect x="3" y="4" width="18" height="16" rx="2"/><path d="M9 4v16"/></svg></summary>
      <a class="app-brand" href="{{app_url('/')}}" aria-label="Novels.db（ND）首页"><img class="app-brand-mark" src="{{app_url('/static/novels-db.svg')}}" width="36" height="36" alt=""><span>Novels<span class="app-brand-subtitle">.db</span></span></a>
    </details>
    <nav class="account-nav" id="app-nav" aria-label="主要导航">
      %for icon, label, href, active in navigation:
      <a href="{{href}}" aria-label="{{label}}" title="{{label}}" aria-current="{{'page' if active else 'false'}}">{{!nav_icons[icon]}}<span>{{label}}</span></a>
      %end
    </nav>
    <details class="app-user-menu">
      <summary aria-label="账号菜单：{{display_name}}" title="{{display_name}}"><span class="app-avatar" aria-hidden="true">{{display_name[:1].upper()}}</span><span class="app-user-name">{{display_name}}</span><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m7 10 5 5 5-5"/></svg></summary>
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
