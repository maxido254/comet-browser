package com.xdm.app.browser

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.text.TextUtils
import android.webkit.WebViewClient
import org.json.JSONObject

/** Plain-language pages for when a site can't be reached or isn't safe to open. */
object ErrorPage {
    /** Used to tell an error page apart from a real page (so it never lands in history). */
    const val TITLE = "Can\u2019t open this page"
    const val TITLE_UNSAFE = "This connection isn\u2019t private"

    fun isOnline(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Exception) {
        true
    }

    /** What went wrong, said kindly, for a WebView error code. */
    fun explain(code: Int, online: Boolean): Pair<String, String> {
        if (!online) return "You\u2019re offline" to "Turn on Wi\u2011Fi or mobile data, then try again."
        return when (code) {
            WebViewClient.ERROR_HOST_LOOKUP ->
                "We can\u2019t find that site" to "Check the address for typos, or try again in a moment."
            WebViewClient.ERROR_TIMEOUT ->
                "That took too long" to "The site isn\u2019t answering right now. Give it a moment and try again."
            WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_IO ->
                "We couldn\u2019t reach the site" to "It may be down, or your connection may have dropped."
            WebViewClient.ERROR_FAILED_SSL_HANDSHAKE ->
                "We couldn\u2019t make a private connection" to "This site\u2019s security setup didn\u2019t work."
            WebViewClient.ERROR_TOO_MANY_REQUESTS ->
                "Too many requests" to "Wait a little while, then try again."
            WebViewClient.ERROR_REDIRECT_LOOP ->
                "This page keeps redirecting" to "Clearing this site\u2019s cookies sometimes fixes it."
            WebViewClient.ERROR_UNSUPPORTED_SCHEME, WebViewClient.ERROR_UNSUPPORTED_AUTH_SCHEME ->
                "Comet can\u2019t open this kind of link" to "Try opening it in another app."
            else -> "Something went wrong" to "Try again. If it keeps happening, the site may be having a problem."
        }
    }

    private fun page(title: String, heading: String, message: String, host: String, button: String, action: String, accent: String): String {
        val h = TextUtils.htmlEncode(heading)
        val m = TextUtils.htmlEncode(message)
        val s = TextUtils.htmlEncode(host)
        return """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${TextUtils.htmlEncode(title)}</title><style>
:root{color-scheme:light dark;--bg:#fff;--fg:#1b1f2a;--mut:#5d6578;--acc:$accent}
@media(prefers-color-scheme:dark){:root{--bg:#120c20;--fg:#e7ebf3;--mut:#9aa4ba}}
body{margin:0;background:var(--bg);color:var(--fg);font:16px/1.5 system-ui,sans-serif;display:flex;min-height:100vh;align-items:center;justify-content:center}
main{max-width:420px;padding:32px 28px}.dot{width:56px;height:56px;border-radius:50%;background:var(--acc);opacity:.18;margin-bottom:22px}
h1{font-size:22px;font-weight:600;margin:0 0 8px}p{color:var(--mut);margin:0 0 6px}.site{font-size:14px;word-break:break-all;margin-bottom:26px}
button{background:var(--acc);color:#fff;border:0;border-radius:24px;padding:12px 26px;font-size:16px}
</style></head><body><main><div class="dot"></div><h1>$h</h1><p>$m</p><p class="site">$s</p>
<button onclick="$action">$button</button></main></body></html>"""
    }

    /** Page for a site that couldn't be reached. [failing] is the address to try again. */
    fun unreachable(ctx: Context, failing: String, code: Int): String {
        val (heading, message) = explain(code, isOnline(ctx))
        val retry = "location.replace(" + JSONObject.quote(failing).replace("&", "&amp;").replace("\"", "&quot;") + ")"
        return page(TITLE, heading, message, hostOf(failing), "Try again", retry, "#7b4dff")
    }

    /** Page for a certificate problem. There is deliberately no way to carry on to the site. */
    fun unsafe(host: String): String =
        page(
            TITLE_UNSAFE,
            "This connection isn\u2019t private",
            "Comet stopped this page because it couldn\u2019t confirm the site is really who it says it is. " +
                "Someone on the network might be pretending to be it.",
            host, "Go back", "history.back()", "#d93025",
        )

    private fun hostOf(url: String): String = try { android.net.Uri.parse(url).host ?: url } catch (_: Exception) { url }
}
