@param Integer status = 500
@param String error = "Error"
@param String path = null
<!doctype html>
<html lang="en" data-theme="dark">
<head>
    <meta charset="utf-8">
    <title>${status} · Hooks Foundry</title>
    <script>document.documentElement.dataset.theme = localStorage.getItem('hf-theme') || (matchMedia('(prefers-color-scheme: light)').matches ? 'light' : 'dark');</script>
    <link rel="icon" href="/img/logo.svg" type="image/svg+xml">
    <link rel="stylesheet" href="/css/app.css">
</head>
<body>
<div class="error-page"><div>
    <img src="/img/logo.svg" alt="">
    <h1>${status} · ${error}</h1>
    <p>@if(status == 404)This page, or what it points to, does not exist anymore.@else Something went wrong while handling ${path}.@endif</p>
    <a class="btn primary" href="/ui/subscriptions">Back to the console</a>
</div></div>
</body>
</html>
