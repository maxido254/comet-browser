D='app/src/main/java/com/xdm/app/browser/'
def edit(f, pairs):
    s=open(f,encoding='utf-8').read()
    for old,new in pairs:
        assert s.count(old)==1,old
        s=s.replace(old,new)
    open(f,'w',encoding='utf-8').write(s)
edit(D+'BrowserTab.kt',[
('''    /** Fills in a tab from the last session''','''    /** Back/forward list and scroll position carried over from before a restart or unload. */
    private var savedState: ByteArray? = null
    private var savedScroll = 0
    private var pendingScroll = 0

    private fun capture() {
        val w = _web ?: return
        savedScroll = w.scrollY
        val parcel = android.os.Parcel.obtain()
        try {
            val bundle = android.os.Bundle()
            savedState = if (w.saveState(bundle) == null) null else { parcel.writeBundle(bundle); parcel.marshall() }
        } catch (_: Exception) {
            savedState = null
        } finally {
            parcel.recycle()
        }
    }

    private fun restoreHistory(w: WebView): Boolean {
        val bytes = savedState ?: return false
        val parcel = android.os.Parcel.obtain()
        return try {
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            val bundle = parcel.readBundle(WebView::class.java.classLoader)
            val ok = bundle != null && w.restoreState(bundle) != null
            if (ok) pendingScroll = savedScroll
            ok
        } catch (_: Exception) {
            false
        } finally {
            parcel.recycle()
        }
    }

    fun writeState(o: org.json.JSONObject) {
        if (!url.startsWith("http")) return
        capture()
        o.put("y", savedScroll)
        val bytes = savedState ?: return
        if (bytes.size <= 100_000) o.put("h", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
    }

    fun readState(o: org.json.JSONObject) {
        savedScroll = o.optInt("y")
        savedState = try {
            o.optString("h").takeIf { it.isNotEmpty() }?.let { android.util.Base64.decode(it, android.util.Base64.NO_WRAP) }
        } catch (_: Exception) {
            null
        }
    }

    /** Fills in a tab from the last session'''),
('restoreUrl?.let { restoreUrl = null; w.loadUrl(it) }','restoreUrl?.let { restoreUrl = null; if (!restoreHistory(w)) w.loadUrl(it) }'),
('web.loadUrl(Omnibox.resolve(input))','web.loadUrl(Omnibox.resolve(input))\n        pendingScroll = 0'),
('override fun onPageFinished(view: WebView, u: String?) {','''override fun onPageFinished(view: WebView, u: String?) {
                val y = pendingScroll
                pendingScroll = 0
                if (y > 0) view.postDelayed({ view.scrollTo(0, y) }, 400)'''),
('        w.stopLoading()\n        (w.parent as? ViewGroup)?.removeView(w)\n        w.destroy()\n        _web = null\n        hasWeb = false\n        canGoBack = false','        capture()\n        w.stopLoading()\n        (w.parent as? ViewGroup)?.removeView(w)\n        w.destroy()\n        _web = null\n        hasWeb = false\n        canGoBack = false'),
])
edit(D+'BrowserHost.kt',[
('.put("t", t.title))','.put("t", t.title).also { t.writeState(it) })'),
('list.forEach { (u, t) ->','list.forEachIndexed { i, (u, t) ->'),
('tab.restore(u, t)\n','tab.restore(u, t)\n                if (saved != null) tab.readState(JSONArray(saved).getJSONObject(i))\n'),
])
