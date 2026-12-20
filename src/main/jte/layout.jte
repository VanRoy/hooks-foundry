@import gg.jte.Content
@import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.Nav
@import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.Notice
@param String title
@param String section
@param Nav nav
@param Content crumbs
@param Content content
@param Notice notice = null
@param Content dialogs = null
<!doctype html>
<html lang="en" data-theme="dark">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>${title} · Hooks Foundry</title>
    <script>document.documentElement.dataset.theme = localStorage.getItem('hf-theme') || (matchMedia('(prefers-color-scheme: light)').matches ? 'light' : 'dark');</script>
    <link rel="icon" href="/img/logo.svg" type="image/svg+xml">
    <link rel="stylesheet" href="/css/app.css">
    <script src="/webjars/htmx.org/dist/htmx.min.js" defer></script>
    <script src="/js/app.js" defer></script>
</head>
<body hx-boost:inherited="true">
<div class="app">
    <nav class="sidebar" aria-label="Main">
        <a class="brand" href="/ui/subscriptions" style="padding:2px 6px 20px;background:none"><img src="/img/logo.svg" alt="" width="40" height="40"><div class="word"><b>HOOKS</b><small>FOUNDRY</small></div></a>
        <div class="section">Webhooks</div>
        <a href="/ui/subscriptions" aria-current="${section.equals("subscriptions") ? "page" : null}">@template.components.icon(name = "subscriptions")Subscriptions<span class="count">${nav.subscriptions()}</span></a>
        <a href="/ui/deliveries" aria-current="${section.equals("deliveries") ? "page" : null}">@template.components.icon(name = "deliveries")Deliveries</a>
        <a href="/ui/deliveries?status=DEAD_LETTER&amp;range=all" aria-current="${section.equals("dead-letters") ? "page" : null}">@template.components.icon(name = "dead-letters")Dead letters@if(nav.deadLetters() > 0)<span class="count hot">${nav.deadLetters()}</span>@endif</a>
        <div class="foot"><span>Hooks Foundry</span><a href="/actuator/health" hx-boost="false" style="padding:0;color:var(--ok);background:none">● Health</a></div>
    </nav>
    <div class="main">
        <header class="topbar">
            <div class="crumbs">${crumbs}</div>
            <div class="spacer"></div>
            <form class="search" action="/ui/deliveries" method="get" role="search">
                @template.components.icon(name = "search")
                <input type="search" name="q" placeholder="Find a delivery: event id, URL, error…" aria-label="Search deliveries">
                <input type="hidden" name="range" value="all">
            </form>
            <button type="button" class="btn icon ghost theme-toggle" title="Toggle theme" aria-label="Toggle theme">@template.components.icon(name = "sun")@template.components.icon(name = "moon")</button>
        </header>
        <main class="content">
            ${content}
        </main>
    </div>
</div>
@if(notice != null)
    <div class="toast" data-tone="${notice.tone()}" role="status">@template.components.icon(name = notice.tone().equals("ok") ? "check" : "warn")${notice.message()}</div>
@endif
@if(dialogs != null)${dialogs}@endif
</body>
</html>
