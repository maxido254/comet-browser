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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.xdm.app.Library
import com.xdm.app.engine.FileTypes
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

    /** Videos found on the current page. Cleared on every new page. Only touched on the main thread. */
    val videos = mutableStateListOf<VideoItem>()
    private val seen = HashSet<String>()
    private val scanHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastScan = 0L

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
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            if (incognito) cacheMode = WebSettings.LOAD_NO_CACHE
        }
        applyPrivacy()
        applyDark()
        // YouTube ads: strip them from the video data before the page reads it (new tabs, when blocking is on).
        if (Settings.adBlock && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(web, YoutubeAds.SCRIPT, YoutubeAds.origins)
        }
        // Tell sites not to track or sell data (new tabs pick this up when it is switched on).
        if (Settings.gpc && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(
                web,
                "try{Object.defineProperty(navigator,'globalPrivacyControl',{value:true});Object.defineProperty(navigator,'doNotTrack',{value:'1'})}catch(e){}",
                setOf("*"),
            )
        }

        // Any file the page offers as a download goes to the multi-connection engine,
        // carrying the page's cookies and referer so logged-in downloads work.
        web.setDownloadListener { dlUrl, ua, disposition, mime, _ ->
            host.onDownload(
                DownloadRequest(
                    dlUrl, headersFor(dlUrl, ua), URLUtil.guessFileName(dlUrl, disposition, mime), mime, incognito,
                )
            )
        }
        // Scrolling can reveal videos that load later, so look again (at most every 1.5 s).
        web.setOnScrollChangeListener { _, _, _, _, _ -> scanSoon(0) }

        web.setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
            findIndex = activeMatchOrdinal
            findCount = numberOfMatches
        }

        web.webViewClient = object : WebViewClient() {
            // If the page's renderer crashes or is killed for memory, replace the tab instead of letting the whole app die.
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                host.recover(this@BrowserTab)
                return true
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (Settings.stripTracking && request.isForMainFrame &&
                    (uri.scheme.equals("http", true) || uri.scheme.equals("https", true))
                ) {
                    TrackingParams.clean(uri)?.let { view.loadUrl(it.toString()); return true }
                }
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
                    // Other apps open only after a tap, so a page can't launch them on its own.
                    "magnet" -> { if (request.hasGesture()) host.onMagnet(uri.toString(), incognito); true }
                    else -> { if (request.hasGesture()) host.openExternal(uri); true }
                }
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (!request.isForMainFrame && AdBlocker.shouldBlock(request.url.toString(), request.url.host, pageHost)) {
                    view.post { blocked++ }
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                val target = request.url.toString()
                if (!request.isForMainFrame && VideoSniffer.looksLikeMedia(target)) view.post { addVideo(target) }
                if (!request.isForMainFrame && VideoSniffer.isHls(target)) view.post { addHls(target) }
                return null
            }

            override fun onPageStarted(view: WebView, u: String?, favicon: Bitmap?) {
                blocked = 0
                applyDesktopViewport(view)
                videos.clear(); seen.clear()
                sync(u)
            }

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
                applyDesktopViewport(view)
                scanSoon(500); scanSoon(3000); scanSoon(8000)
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

    /** The headers a download of [target] needs: the browser's identity, cookies and referer. */
    fun headersFor(target: String, ua: String? = null): Map<String, String> {
        val cookie = cookies().getCookie(target)
        return buildMap {
            put("User-Agent", ua?.takeIf { it.isNotEmpty() } ?: web.settings.userAgentString)
            if (!cookie.isNullOrEmpty()) put("Cookie", cookie)
            if (url.startsWith("http")) put("Referer", url)
        }
    }

    private val hlsProbe = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "comet-hls-probe").apply { isDaemon = true } }
    private val hlsTool = com.xdm.app.engine.HlsDownloader()

    /** A streamed video: look inside the playlist (off the main thread) and list each quality on offer. */
    private fun addHls(u: String) {
        if (videos.size >= 40) return
        val key = u.substringBefore('#')
        if (!seen.add(key)) return
        val headers = headersFor(key)
        val pageTitle = title
        hlsProbe.execute {
            val found = hlsTool.probe(key, headers)
            scanHandler.post {
                for ((label, link) in found.take(6)) {
                    if (videos.size >= 40 || videos.any { it.url == link }) continue
                    val name = pageTitle.take(40).ifBlank { "Video" } + (if (label.isNotEmpty()) " · $label" else "")
                    videos.add(VideoItem(link, name, "mp4", hls = true).also { it.size = 0 })
                }
            }
        }
    }

    private fun addVideo(u: String) {
        if (videos.size >= 40 || !u.startsWith("http", true) || !VideoSniffer.looksLikeMedia(u)) return
        val key = u.substringBefore('#')
        if (!seen.add(key)) return
        val item = VideoItem(key, VideoSniffer.labelFor(key, title), FileTypes.extOf(key.substringBefore('?')).ifEmpty { "mp4" })
        videos.add(item)
        VideoSniffer.lookupSize(item, headersFor(key)) {
            // Re-publish the row so the size appears.
            scanHandler.post { val i = videos.indexOf(item); if (i >= 0) videos[i] = item }
        }
    }

    /** Reads the page's own media tags. Runs a moment after the page changes, and is rate limited. */
    fun scanSoon(delayMs: Long) {
        scanHandler.postDelayed({
            val now = System.currentTimeMillis()
            if (now - lastScan < 1500 || isStart) return@postDelayed
            lastScan = now
            web.evaluateJavascript(VideoSniffer.SCAN_JS) { raw ->
                val json = try { org.json.JSONTokener(raw).nextValue() as? String } catch (_: Exception) { null }
                VideoSniffer.parse(json).forEach { if (VideoSniffer.isHls(it)) addHls(it) else addVideo(it) }
            }
        }, delayMs)
    }

    fun rescanVideos() { lastScan = 0; scanSoon(0) }

    private fun sync(u: String?) {
        url = u ?: ""
        pageHost = try { Uri.parse(url).host } catch (_: Exception) { null }
        if (isStart) title = if (incognito) "Incognito tab" else "New tab"
        canGoBack = web.canGoBack()
        canGoForward = web.canGoForward()
    }

    fun load(input: String) { web.loadUrl(Omnibox.resolve(input)) }

    /** The home screen is drawn natively, so a start tab is just a blank page underneath it. */
    fun showStart() {
        web.loadUrl("about:blank")
    }

    /** Reads the visible text of the page (first 12,000 characters) for Comet AI. */
    fun readPage(done: (String) -> Unit) {
        web.evaluateJavascript(
            "(function(){try{return (document.body&&document.body.innerText||'').slice(0,12000);}catch(e){return '';}})()"
        ) { raw ->
            val text = try {
                (org.json.JSONTokener(raw).nextValue() as? String).orEmpty()
            } catch (_: Exception) {
                ""
            }
            done(text)
        }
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

    fun applyPrivacy() { cookies().setAcceptThirdPartyCookies(web, !Settings.blockThirdParty) }

    fun reloadOrStop() { if (progress < 100) web.stopLoading() else web.reload() }

    fun useDesktopSite(on: Boolean) {
        desktop = on
        web.settings.userAgentString = if (on) DESKTOP_UA else mobileUa
        web.settings.useWideViewPort = true
        web.settings.loadWithOverviewMode = true
        // Load the address again instead of reloading, so a cached phone version isn't reused.
        if (!isStart && url.startsWith("http")) web.loadUrl(url)
    }

    /** Makes a page lay out at desktop width, the way Chrome's "Desktop site" does. */
    private fun applyDesktopViewport(view: WebView) {
        if (!desktop) return
        view.evaluateJavascript(
            "(function(){var m=document.querySelector('meta[name=viewport]');" +
                "if(!m){m=document.createElement('meta');m.name='viewport';(document.head||document.documentElement).appendChild(m);}" +
                "m.setAttribute('content','width=1280');})()",
            null,
        )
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
        scanHandler.removeCallbacksAndMessages(null)
        web.stopLoading()
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
    }
}
