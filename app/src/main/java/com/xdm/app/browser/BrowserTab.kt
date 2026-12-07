package com.xdm.app.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.xdm.app.Library
import com.xdm.app.R
import com.xdm.app.Settings
import androidx.webkit.WebSettingsCompat
import java.io.ByteArrayInputStream

private const val DESKTOP_UA =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

/** Name of the WebView profile that every incognito tab shares. Deleted when the last one closes. */
const val INCOGNITO_PROFILE = "CometIncognito"

class DownloadRequest(
    val url: String,
    val headers: Map<String, String>,
    val fileName: String,
    val mime: String?,
    val incognito: Boolean,
)

object Omnibox {
    /** Quick searches: type "yt lofi" to search YouTube without changing your engine. */
    private val shortcuts = mapOf(
        "g" to "https://www.google.com/search?q=%s",
        "yt" to "https://www.youtube.com/results?search_query=%s",
        "w" to "https://en.wikipedia.org/w/index.php?search=%s",
        "gh" to "https://github.com/search?q=%s",
        "maps" to "https://www.google.com/maps/search/%s",
        "img" to "https://www.google.com/search?tbm=isch&q=%s",
        "ddg" to "https://duckduckgo.com/?q=%s",
    )

    /** Turns what the user typed into a URL: addresses get https, anything else becomes a search. */
    fun resolve(raw: String): String {
        val t = raw.trim()
        if (t.startsWith("http://", true) || t.startsWith("https://", true)) return t
        val first = t.substringBefore(' ').lowercase()
        val rest = t.substringAfter(' ', "").trim()
        if (rest.isNotEmpty()) shortcuts[first]?.let { return it.replace("%s", Uri.encode(rest)) }
        val looksLikeHost = !t.contains(' ') && (t.contains('.') || t.startsWith("localhost"))
        return if (looksLikeHost) "https://$t" else Settings.searchUrl(t)
    }
}

class BrowserTab(
    context: Context,
    private val host: BrowserHost,
    val incognito: Boolean = false,
) {
    val id = host.nextTabId()

    var title by mutableStateOf("New tab")
    var url by mutableStateOf("")
    var progress by mutableIntStateOf(100)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var desktop by mutableStateOf(false)
    var blocked by mutableIntStateOf(0)

    // Find in page
    var findIndex by mutableIntStateOf(0)
    var findCount by mutableIntStateOf(0)

    val web = WebView(context)

    /** Host of the page being shown. Read from the request thread, so it is kept as a plain field. */
    @Volatile private var pageHost: String? = null

    /** Set when we swapped http for https, so a site without https can fall back. */
    private var upgradedFrom: String? = null
    private var upgradedTo: String? = null

    /** Set for an incognito tab running in its own profile. Null means it shares the normal one. */
    private var profile: Profile? = null

    init {
        // The profile has to be chosen before the WebView is used for anything else.
        if (incognito && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            try {
                val p = ProfileStore.getInstance().getOrCreateProfile(INCOGNITO_PROFILE)
                WebViewCompat.setProfile(web, INCOGNITO_PROFILE)
                profile = p
            } catch (_: Exception) {
                profile = null
            }
        }
    }

    /** True when this tab's cookies and site data really are separate from normal tabs. */
    val isolated: Boolean get() = profile != null

    private val mobileUa: String = web.settings.userAgentString

    val isStart: Boolean get() = url.isEmpty() || url == "about:blank"

    init { configure() }

    private fun cookies(): CookieManager = profile?.cookieManager ?: CookieManager.getInstance()

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure() {
        web.settings.apply {
            javaScriptEnabled = true
            javaScriptCanOpenWindowsAutomatically = false // no pop-ups without a tap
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
            if (incognito) cacheMode = WebSettings.LOAD_NO_CACHE
        }
        cookies().setAcceptThirdPartyCookies(web, false)
        applyDark()

        // Any file the page offers as a download goes to the multi-connection engine,
        // carrying the page's cookies and referer so logged-in downloads work.
        web.setDownloadListener { dlUrl, ua, disposition, mime, _ ->
            val cookie = cookies().getCookie(dlUrl)
            val headers = buildMap<String, String> {
                if (!ua.isNullOrEmpty()) put("User-Agent", ua)
                if (!cookie.isNullOrEmpty()) put("Cookie", cookie)
                if (url.startsWith("http")) put("Referer", url)
            }
            host.onDownload(
                DownloadRequest(dlUrl, headers, URLUtil.guessFileName(dlUrl, disposition, mime), mime, incognito)
            )
        }

        web.setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
            findIndex = activeMatchOrdinal
            findCount = numberOfMatches
        }

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (Settings.httpsUpgrade && request.isForMainFrame && uri.scheme.equals("http", true) &&
                    !isLocalHost(uri.host) && uri.toString() != upgradedFrom
                ) {
                    val secure = uri.buildUpon().scheme("https").build().toString()
                    upgradedFrom = uri.toString()
                    upgradedTo = secure
                    view.loadUrl(secure)
                    return true
                }
                return when (uri.scheme?.lowercase()) {
                    "http", "https", "about", "data", "blob", "javascript", "file" -> false
                    "magnet" -> { host.onMagnet(uri.toString(), incognito); true }
                    else -> { host.openExternal(uri); true }
                }
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (!request.isForMainFrame && AdBlocker.shouldBlock(request.url.host, pageHost)) {
                    view.post { blocked++ }
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun onPageStarted(view: WebView, u: String?, favicon: Bitmap?) { blocked = 0; sync(u) }

            override fun onPageCommitVisible(view: WebView, u: String?) {
                AdBlocker.cosmeticScript(pageHost)?.let { view.evaluateJavascript(it, null) }
            }

            // https upgrade failed: the site has no https, so go back to what the user asked for.
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame && upgradedTo != null && request.url.toString() == upgradedTo) {
                    val original = upgradedFrom
                    upgradedTo = null
                    if (original != null) view.loadUrl(original)
                }
            }

            override fun onPageFinished(view: WebView, u: String?) {
                sync(u)
                AdBlocker.cosmeticScript(pageHost)?.let { view.evaluateJavascript(it, null) }
                // Incognito tabs leave no history behind.
                if (!incognito && !isStart && url.startsWith("http")) {
                    Library.addHistory(view.title ?: "", url)
                }
            }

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

            // <input type="file"> and camera/gallery capture.
            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean = host.chooseFile(filePathCallback, fileChooserParams)
        }
    }

    private fun sync(u: String?) {
        url = u ?: ""
        pageHost = try { Uri.parse(url).host } catch (_: Exception) { null }
        if (isStart) title = if (incognito) "Incognito tab" else "New tab"
        canGoBack = web.canGoBack()
        canGoForward = web.canGoForward()
    }

    fun load(input: String) { web.loadUrl(Omnibox.resolve(input)) }

    fun showStart() {
        val logo = "data:image/png;base64," + Base64.encodeToString(
            web.context.resources.openRawResource(R.raw.comet_logo_small).use { it.readBytes() },
            Base64.NO_WRAP,
        )
        web.loadDataWithBaseURL("about:blank", startPageHtml(logo, incognito, isolated, Settings.template(), Settings.engineName()), "text/html", "utf-8", null)
    }

    private fun isLocalHost(h: String?): Boolean =
        h == null || h == "localhost" || h.endsWith(".local") || h.all { it.isDigit() || it == '.' || it == ':' }

    /** Hostname of the page, used by the per-site ad blocker switch. */
    val siteHost: String? get() = pageHost

    /** Makes pages dark when the setting is on (needs a recent WebView; silently skipped otherwise). */
    fun applyDark() {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(web.settings, Settings.darkPages)
        }
    }

    fun reloadOrStop() { if (progress < 100) web.stopLoading() else web.reload() }

    fun useDesktopSite(on: Boolean) {
        desktop = on
        web.settings.userAgentString = if (on) DESKTOP_UA else mobileUa
        if (!isStart) web.reload()
    }

    // ---- find in page ----

    fun find(query: String) {
        if (query.isEmpty()) endFind() else web.findAllAsync(query)
    }

    fun findNext(forward: Boolean) { web.findNext(forward) }

    fun endFind() {
        web.clearMatches()
        findIndex = 0
        findCount = 0
    }

    fun destroy() {
        web.stopLoading()
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
    }
}
