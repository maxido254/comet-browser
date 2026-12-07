package com.xdm.app.browser

/** The page a new tab shows. [logoUri] is a data: URI so the page needs no network or file access. */
fun startPageHtml(logoUri: String, incognito: Boolean, isolated: Boolean, searchTemplate: String, engineName: String): String {
    val head = if (incognito) {
        val note = if (isolated) {
            "Comet won't save history, cookies or site data from incognito tabs. They are wiped when the last one closes."
        } else {
            "Comet won't save history from incognito tabs. This device's WebView can't keep their cookies separate, so sites may still share cookies with your normal tabs."
        }
        """<h1>Incognito</h1><p class="n">$note</p>"""
    } else {
        """<div class="logo"><img src="$logoUri" alt="Comet"></div><p>Browser and download manager</p>"""
    }
    val bg = if (incognito) "#14101f" else "#0f1115"
    val accent = if (incognito) "#b69cff" else "#2fa4c9"
    return """<!doctype html><html><head>
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
body{margin:0;min-height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;background:$bg;color:#e8eaf0;font-family:system-ui,sans-serif}
h1{font-size:34px;margin:0 0 8px;letter-spacing:-1px;color:$accent}
.logo{background:#fff;border-radius:22px;padding:14px 22px;margin-bottom:14px}
.logo img{display:block;width:min(200px,50vw);height:auto}
p{margin:0 0 22px;color:#8b93a7;font-size:14px;text-align:center}
p.n{max-width:360px;line-height:1.5}
form{width:min(520px,88vw)}
input{width:100%;box-sizing:border-box;padding:14px 18px;border-radius:26px;border:1px solid #2a2f3a;background:#181b22;color:inherit;font-size:16px;outline:none}
.l{display:flex;gap:10px;margin-top:22px;flex-wrap:wrap;justify-content:center}
.l a{padding:10px 16px;border-radius:18px;background:#181b22;color:#e8eaf0;text-decoration:none;font-size:14px;border:1px solid #2a2f3a}
</style></head><body>
$head
<form id="f"><input id="q" placeholder="Search with $engineName" autocomplete="off"></form>
<script>document.getElementById('f').onsubmit=function(e){e.preventDefault();var v=document.getElementById('q').value.trim();if(v)location.href=${org.json.JSONObject.quote(searchTemplate)}.replace('%s',encodeURIComponent(v));};</script>
<div class="l"><a href="https://en.wikipedia.org">Wikipedia</a><a href="https://www.youtube.com">YouTube</a><a href="https://github.com">GitHub</a><a href="https://archive.org">Internet Archive</a></div>
</body></html>"""
}
