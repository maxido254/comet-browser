package com.xdm.app.browser

const val START_PAGE_HTML = """<!doctype html><html><head>
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
body{margin:0;min-height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;background:#0f1115;color:#e8eaf0;font-family:system-ui,sans-serif}
h1{font-size:40px;margin:0 0 4px;letter-spacing:-1px}h1 b{color:#ff6b35}
p{margin:0 0 22px;color:#8b93a7;font-size:14px}
form{width:min(520px,88vw)}
input{width:100%;box-sizing:border-box;padding:14px 18px;border-radius:26px;border:1px solid #2a2f3a;background:#181b22;color:inherit;font-size:16px;outline:none}
.l{display:flex;gap:10px;margin-top:22px;flex-wrap:wrap;justify-content:center}
.l a{padding:10px 16px;border-radius:18px;background:#181b22;color:#e8eaf0;text-decoration:none;font-size:14px;border:1px solid #2a2f3a}
</style></head><body>
<h1><b>Maxx</b></h1><p>Browser and download manager</p>
<form action="https://duckduckgo.com/" method="get"><input name="q" placeholder="Search the web" autocomplete="off"></form>
<div class="l"><a href="https://en.wikipedia.org">Wikipedia</a><a href="https://www.youtube.com">YouTube</a><a href="https://github.com">GitHub</a><a href="https://archive.org">Internet Archive</a></div>
</body></html>"""
