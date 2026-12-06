package com.xdm.app.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.ByteArrayInputStream

private const val DESKTOP_UA =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

class DownloadRequest(val url: String, val headers: Map<String, String>, val fileName: String)

object Omnibox {
    /** Turns what the user typed into a URL: addresses get https, anything else becomes a search. */
    fun resolve(raw: String): String {
        val t = raw.trim()
        if (t.startsWith("http://", true) || t.startsWith("https://", true)) return t
        val looksLikeHost = !t.contains(' ') && (t.contains('.') || t.startsWith("localhost"))
        return if (looksLikeHost) "https://$t" else "https://duckduckgo.com/?q=" + Uri.encode(t)
    }
}

class BrowserTab(context: Context, private val host: BrowserHost) {
    val id = host.nextTabId()

    var title by mutableStateOf("New tab")
    var url by mutableStateOf("")
    var progress by mutableIntStateOf(100)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var desktop by mutableStateOf(false)
    var blocked by mutableIntStateOf(0)

    val web = WebView(context)
    private val mobileUa: String = web.settings.userAgentString

    val isStart: Boolean get() = url.isEmpty() || url == "about:blank"

    init { configure() }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure() {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            safeBrowsingEnabled = true
            allowFileAccess = false
            allowContentAccess = false
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)

        // Any file the page offers as a download goes to the multi-connection engine,
        // carrying the page's cookies and referer so logged-in downloads work.
        web.setDownloadListener { dlUrl, ua, disposition, mime, _ ->
            val cookie = CookieManager.getInstance().getCookie(dlUrl)
            val headers = buildMap<String, String> {
                if (!ua.isNullOrEmpty()) put("User-Agent", ua)
                if (!cookie.isNullOrEmpty()) put("Cookie", cookie)
                if (url.startsWith("http")) put("Referer", url)
            }
            host.onDownload(DownloadRequest(dlUrl, headers, URLUtil.guessFileName(dlUrl, disposition, mime)))
        }

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                return when (uri.scheme?.lowercase()) {
                    "http", "https", "about", "data", "blob", "javascript", "file" -> false
                    "magnet" -> { host.onMagnet(uri.toString()); true }
                    else -> { host.openExternal(uri); true }
                }
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (AdBlocker.shouldBlock(request.url.host)) {
                    view.post { blocked++ }
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun onPageStarted(view: WebView, u: String?, favicon: Bitmap?) { blocked = 0; sync(u) }
            override fun onPageFinished(view: WebView, u: String?) { sync(u) }
            override fun doUpdateVisitedHistory(view: WebView, u: String?, isReload: Boolean) { sync(u) }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }

            override fun onReceivedTitle(view: WebView, t: String?) {
                if (t != null && t.isNotBlank() && !t.startsWith("about:")) title = t
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                host.showCustomView(view, callback)
            }

            override fun onHideCustomView() { host.hideCustomView() }
        }
    }

    private fun sync(u: String?) {
        url = u ?: ""
        if (isStart) title = "New tab"
        canGoBack = web.canGoBack()
        canGoForward = web.canGoForward()
    }

    fun load(input: String) { web.loadUrl(Omnibox.resolve(input)) }

    fun showStart() {
        web.loadDataWithBaseURL("about:blank", START_PAGE_HTML, "text/html", "utf-8", null)
    }

    fun reloadOrStop() { if (progress < 100) web.stopLoading() else web.reload() }

    fun setDesktop(on: Boolean) {
        desktop = on
        web.settings.userAgentString = if (on) DESKTOP_UA else mobileUa
        if (!isStart) web.reload()
    }

    fun destroy() {
        web.stopLoading()
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
    }
}
