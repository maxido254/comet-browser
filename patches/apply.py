import json
def sub(path, old, new):
    s = open(path, encoding='utf-8').read()
    assert s.count(old) == 1, (path, old)
    open(path, 'w', encoding='utf-8').write(s.replace(old, new))

COLLECT = r"""(()=>{const skip='script,style,noscript,textarea,input,select,code,pre,[contenteditable],[translate=no]';const w=document.createTreeWalker(document.body,4);const n=[];let t;while((t=w.nextNode())&&n.length<1500){const p=t.parentElement;if(p&&!p.closest(skip)&&/\p{L}/u.test(t.nodeValue)&&p.getClientRects().length)n.push(t);}window.__cometTr=n;return n.map(x=>x.nodeValue.replace(/\s+/g,' ').trim().slice(0,1000));})()"""
APPLY = r"""(a=>{(window.__cometTr||[]).forEach((n,i)=>{if(a[i])n.nodeValue=n.nodeValue.match(/^\s*/)[0]+a[i]+n.nodeValue.match(/\s*$/)[0];});})"""

# Desktop
open('desktop/src/main/inpage.js', 'w').write("""'use strict';
// Translates the text of the open page in place, so signed-in pages work. The page's text is sent to Google.
const { net } = require('electron');
const COLLECT = """ + json.dumps(COLLECT) + """;
const APPLY = """ + json.dumps(APPLY) + """;

async function batch(lines, tl) {
  const r = await net.fetch('https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&dt=t&tl=' + encodeURIComponent(tl),
    { method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body: new URLSearchParams({ q: lines.join('\\n') }).toString() });
  if (!r.ok) throw new Error('translate ' + r.status);
  const out = (await r.json())[0].map((x) => x[0]).join('').split('\\n');
  return out.length === lines.length ? out : lines.map(() => '');
}

async function translate(wc, tl) {
  const run = (code) => wc.executeJavaScriptInIsolatedWorld(999, [{ code }]);
  const url = wc.getURL(); const text = await run(COLLECT);
  for (let i = 0, done = []; i < text.length;) {
    const part = []; let size = 0;
    while (i < text.length && (!part.length || size + text[i].length < 4000)) { size += text[i].length; part.push(text[i++]); }
    done.push(...await batch(part, tl));
    if (wc.isDestroyed() || wc.getURL() !== url) return;
    await run(APPLY + '(' + JSON.stringify(done) + ')');
  }
}

module.exports = { translate };
""")
sub('desktop/src/main/main.js', "    { label: 'Select all', click: () => w.selectAll() }, { type: 'separator' },",
    """    { label: 'Translate here (sends page text to Google)', enabled: /^https?:/.test(w.getURL()), click: () => { const l = app.getLocale(); require('./inpage').translate(w, l.startsWith('zh') ? l : l.split('-')[0]).catch(() => dialog.showMessageBox(ctx.win, { message: 'This page could not be translated.' })); } },
    { label: 'Select all', click: () => w.selectAll() }, { type: 'separator' },""")

# Android
T = 'app/src/main/java/com/xdm/app/browser/BrowserTab.kt'
def kt(js): return '"""' + js.replace('$', "${'$'}") + '"""'
sub(T, "    /** Shows only the article.", """    /** Translates the text in place, so signed-in pages work. The page's text is sent to Google. */
    fun translateHere() {
        val w = _web ?: return
        if (!url.startsWith("http")) return
        val locale = java.util.Locale.getDefault()
        val code = if (locale.language == "zh") locale.toLanguageTag() else locale.language
        val page = url
        w.evaluateJavascript(""" + kt(COLLECT) + """) { raw ->
            Thread {
                try {
                    val text = org.json.JSONArray(raw)
                    val done = org.json.JSONArray()
                    var i = 0
                    while (i < text.length()) {
                        val part = mutableListOf<String>()
                        var size = 0
                        while (i < text.length() && (part.isEmpty() || size + text.getString(i).length < 4000)) {
                            size += text.getString(i).length
                            part.add(text.getString(i++))
                        }
                        translateBatch(part, code).forEach { done.put(it) }
                        val js = """ + kt(APPLY) + """ + "(" + done.toString() + ")"
                        w.post { if (_web === w && url == page) w.evaluateJavascript(js, null) }
                    }
                } catch (_: Exception) {
                    w.post { android.widget.Toast.makeText(ctx, "This page could not be translated.", android.widget.Toast.LENGTH_SHORT).show() }
                }
            }.start()
        }
    }

    private fun translateBatch(lines: List<String>, to: String): List<String> {
        val c = java.net.URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&dt=t&tl=" + to)
            .openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 15000
        c.doOutput = true
        c.outputStream.use { it.write(("q=" + java.net.URLEncoder.encode(lines.joinToString("\\n"), "UTF-8")).toByteArray()) }
        val rows = org.json.JSONArray(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray(0)
        val out = (0 until rows.length()).joinToString("") { rows.getJSONArray(it).getString(0) }.split("\\n")
        return if (out.size == lines.size) out else lines.map { "" }
    }

    /** Shows only the article.""")
sub('app/src/main/java/com/xdm/app/MainActivity.kt', "        translate = { tab.translate() },\n", "        translate = { tab.translate() },\n        translateHere = { tab.translateHere() },\n")
B = 'app/src/main/java/com/xdm/app/ui/BrowserChrome.kt'
sub(B, "    val translate: () -> Unit,\n", "    val translate: () -> Unit,\n    val translateHere: () -> Unit,\n")
sub(B, 'MenuRow(Ic.SEARCH, "Translate page", null, enabled = !s.isStart) { act(a.translate) }',
    'MenuRow(Ic.SEARCH, "Translate page", null, enabled = !s.isStart) { act(a.translate) }\n                    MenuRow(Ic.SEARCH, "Translate here (sends text to Google)", null, enabled = !s.isStart) { act(a.translateHere) }')
