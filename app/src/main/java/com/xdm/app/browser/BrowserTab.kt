package com.xdm.app.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.print.PrintAttributes
import android.print.PrintManager
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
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
import org.json.JSONObject
import com.xdm.app.Vault
import com.xdm.app.VaultScript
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
    /** Quick searches: type "yt lofi" to search YouTube straight from the address bar. */
    private val shortcuts = mapOf(
        "g" to "https://www.google.com/search?q=%s",
        "yt" to "https://www.youtube.com/results?search_query=%s",
        "w" to "https://en.wikipedia.org/w/index.php?search=%s",
        "gh" to "https://github.com/search?q=%s",
        "maps" to "https://www.google.com/maps/search/%s",
        "img" to "https://www.google.com/search?tbm=isch&q=%s",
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

    private val ctx: Context = context
    private var _web: WebView? = null

    /** The page. It is built the first time it is needed, so tabs that are only listed cost almost nothing. */
    val web: WebView get() = _web ?: createWeb()

    /** True while a page is loaded in memory for this tab. */
    var hasWeb by mutableStateOf(false)
        private set

    /** Address to open the first time a restored (or unloaded) tab is shown. */
    private var restoreUrl: String? = null

    @Volatile var lastUsed = System.currentTimeMillis()

    /** A sign-in worth saving, shown as a bar under the page. */
    class SavePrompt(val origin: String, val user: String, val pass: String, val update: Boolean)
    var savePrompt by mutableStateOf<SavePrompt?>(null)

    /** Saved sign-ins that can be filled into the page the person just tapped. */
    class FillOffer(val origin: String, val logins: List<Vault.Login>)
    var fillOffer by mutableStateOf<FillOffer?>(null)

    private class PendingLogin(val origin: String, val user: String, val pass: String, val time: Long)
    private var pendingLogin: PendingLogin? = null
    private val main = Handler(Looper.getMainLooper())

    /** Host of the page being shown. Read from the request thread, so it is kept as a plain field. */
    @Volatile private var pageHost: String? = null

    /** Set when we swapped http for https, so a site without https can fall back. */
    private var upgradedFrom: String? = null
    private var upgradedTo: String? = null

    /** Set for an incognito tab running in its own profile. Null means it shares the normal one. */
    private var profile: Profile? = null

    /** True when this tab's cookies and site data really are separate from normal tabs. */
    val isolated: Boolean
        get() = if (_web != null) profile != null
        else incognito && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    private var mobileUa: String = ""

    val isStart: Boolean get() = url.isEmpty() || url == "about:blank"

    private fun createWeb(): WebView {
        val w = WebView(ctx)
        _web = w
        hasWeb = true
        // The profile has to be chosen before the WebView is used for anything else.
        if (incognito && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            try {
                val p = ProfileStore.getInstance().getOrCreateProfile(INCOGNITO_PROFILE)
                WebViewCompat.setProfile(w, INCOGNITO_PROFILE)
                profile = p
            } catch (_: Exception) {
                profile = null
            }
        }
        mobileUa = w.settings.userAgentString
        configure(w)
        if (desktop) w.settings.userAgentString = DESKTOP_UA
        restoreUrl?.let { restoreUrl = null; if (!restoreHistory(w)) w.loadUrl(it) }
        return w
    }

    /** Back/forward list and scroll position carried over from before a restart or unload. */
    private var savedState: ByteArray? = null

    /** True when the last touch began on something that scrolls or pans by itself. */
    @Volatile var touchInPanel = false
        private set

    private inner class PullGuard {
        @android.webkit.JavascriptInterface
        fun set(inside: Boolean) { touchInPanel = inside }
    }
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

    /** Keeps trying while the page is still growing. Stops as soon as the person scrolls. */
    private fun restoreScroll(v: WebView, y: Int, tries: Int, last: Int) {
        v.postDelayed({
            if (_web === v && v.scrollY == last) {
                v.scrollTo(0, y)
                if (v.scrollY < y - 20 && tries > 0) restoreScroll(v, y, tries - 1, v.scrollY)
            }
        }, 500)
    }

    fun writeState(o: org.json.JSONObject) {
        if (!url.startsWith("http")) return
        capture()
        o.put("y", savedScroll)
        val bytes = savedState ?: return
        if (bytes.size <= 1_000_000) o.put("h", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
    }

    fun readState(o: org.json.JSONObject) {
        savedScroll = o.optInt("y")
        savedState = try {
            o.optString("h").takeIf { it.isNotEmpty() }?.let { android.util.Base64.decode(it, android.util.Base64.NO_WRAP) }
        } catch (_: Exception) {
            null
        }
    }

    /** Fills in a tab from the last session without building a page. It loads when first shown. */
    fun restore(address: String, pageTitle: String) {
        url = address
        if (pageTitle.isNotBlank()) title = pageTitle
        pageHost = try { Uri.parse(address).host } catch (_: Exception) { null }
        if (address.startsWith("http")) restoreUrl = address
    }

    private fun cookies(): CookieManager = profile?.cookieManager ?: CookieManager.getInstance()

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure(web: WebView) {
        web.addJavascriptInterface(PullGuard(), "CometPull")
        web.settings.apply {
            javaScriptEnabled = true
            javaScriptCanOpenWindowsAutomatically = false // no pop-ups without a tap
            setSupportMultipleWindows(true)
            setGeolocationEnabled(true) // the page still has to ask, and the person still has to say yes
            textZoom = Settings.textZoom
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
        setUpVault(web)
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

        web.setOnLongClickListener {
            val type = web.hitTestResult.type
            if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE ||
                type == WebView.HitTestResult.IMAGE_TYPE
            ) {
                val extra = web.hitTestResult.extra
                val reply = object : Handler(Looper.getMainLooper()) {
                    override fun handleMessage(msg: Message) {
                        val link = msg.data.getString("url")?.takeIf { it.startsWith("http", true) }
                        val image = (msg.data.getString("src") ?: if (type != WebView.HitTestResult.SRC_ANCHOR_TYPE) extra else null)
                            ?.takeIf { it.startsWith("http", true) }
                        if (link != null || image != null) host.showLinkMenu(this@BrowserTab, link, image)
                    }
                }
                web.requestFocusNodeHref(reply.obtainMessage())
                true
            } else {
                false
            }
        }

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
                fillOffer = null
                sync(u)
            }

            override fun onPageCommitVisible(view: WebView, u: String?) {
                AdBlocker.cosmeticScript(pageHost)?.let { view.evaluateJavascript(it, null) }
            }

            // https upgrade failed (the site has no https): go back to what the person asked for.
            // Any other failure of the main page gets a plain-language page with a "Try again" button.
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                if (upgradedTo != null && request.url.toString() == upgradedTo) {
                    val original = upgradedFrom
                    upgradedTo = null
                    if (original != null) { view.loadUrl(original); return }
                }
                if (error.errorCode == WebViewClient.ERROR_UNKNOWN) return // cancelled: a download or a blocked link
                val failing = request.url.toString()
                view.loadDataWithBaseURL(failing, ErrorPage.unreachable(ctx, failing, error.errorCode), "text/html", "utf-8", failing)
            }

            // A certificate that can't be trusted could mean someone is pretending to be the site.
            // There is no "continue anyway": the page is stopped and Comet explains why.
            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                val isMain = error.url == view.url || error.url == this@BrowserTab.url
                if (!isMain) return
                val h = try { Uri.parse(error.url).host } catch (_: Exception) { null } ?: "this site"
                view.loadDataWithBaseURL(error.url, ErrorPage.unsafe(h), "text/html", "utf-8", error.url)
            }

            override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, hostName: String, realm: String?) {
                host.askSignIn(handler, hostName, realm ?: "")
            }

            override fun onPageFinished(view: WebView, u: String?) {
                touchInPanel = false
                view.evaluateJavascript(PULL_JS, null)
                val y = pendingScroll
                pendingScroll = 0
                if (y > 0) restoreScroll(view, y, 20, view.scrollY)
                sync(u)
                AdBlocker.cosmeticScript(pageHost)?.let { view.evaluateJavascript(it, null) }
                applyDesktopViewport(view)
                scanSoon(500); scanSoon(3000); scanSoon(8000)
                // Incognito tabs leave no history behind.
                val shown = view.title ?: ""
                if (!incognito && !isStart && url.startsWith("http") && shown != ErrorPage.TITLE && shown != ErrorPage.TITLE_UNSAFE) {
                    Library.addHistory(shown, url)
                }
                if (pendingLogin != null) checkLoginSoon(300)
            }

            override fun doUpdateVisitedHistory(view: WebView, u: String?, isReload: Boolean) { sync(u) }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }

            override fun onReceivedTitle(view: WebView, t: String?) {
                if (t != null && t.isNotBlank() && !t.startsWith("about:")) title = t
            }

            // Camera, microphone and location: the site asks, the person decides, Comet remembers.
            override fun onPermissionRequest(request: PermissionRequest) { host.askPermission(this@BrowserTab, request) }
            override fun onPermissionRequestCanceled(request: PermissionRequest) { host.cancelPermission(request) }
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                host.askLocation(this@BrowserTab, origin, callback)
            }
            override fun onGeolocationPermissionsHidePrompt() { host.cancelLocation() }

            // A link that opens in a new window becomes a new tab. Pages can't open one without a tap.
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                if (!isUserGesture) return false
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                val t = host.newTab(null, incognito, background = false)
                transport.webView = t.web
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) { host.closeTab(host.tabs.indexOf(this@BrowserTab)) }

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
            put("User-Agent", ua?.takeIf { it.isNotEmpty() } ?: _web?.settings?.userAgentString ?: DESKTOP_UA)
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
            val w = _web ?: return@postDelayed
            w.evaluateJavascript(VideoSniffer.SCAN_JS) { raw ->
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
        _web?.let { canGoBack = it.canGoBack(); canGoForward = it.canGoForward() }
        host.sessionChanged()
    }

    fun load(input: String) {
        restoreUrl = null
        web.loadUrl(Omnibox.resolve(input))
        pendingScroll = 0
    }

    /** The home screen is drawn natively, so a start tab is just a blank page underneath it. */
    fun showStart() {
        restoreUrl = null
        savePrompt = null; fillOffer = null
        if (_web != null) web.loadUrl("about:blank") else { url = ""; title = if (incognito) "Incognito tab" else "New tab" }
    }

    /** Reads the visible text of the page (first 12,000 characters) for Comet AI. */
    fun readPage(done: (String) -> Unit) {
        val w = _web
        if (w == null) { done(""); return }
        w.evaluateJavascript(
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
        val w = _web ?: return
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(w.settings, Settings.darkPages)
        }
    }

    fun applyPrivacy() { _web?.let { cookies().setAcceptThirdPartyCookies(it, !Settings.blockThirdParty) } }

    fun applyTextSize() { _web?.settings?.textZoom = Settings.textZoom }

    fun reloadOrStop() {
        val w = _web ?: return
        if (progress < 100) w.stopLoading() else w.reload()
    }

    /** Opens Android's print sheet, which can also save the page as a PDF. */
    /** Opens the page through Google Translate, into the phone's language. */
    fun translate() {
        if (!url.startsWith("http")) return
        val locale = java.util.Locale.getDefault()
        val code = if (locale.language == "zh") locale.toLanguageTag() else locale.language
        load("https://translate.google.com/translate?sl=auto&tl=" + code + "&u=" + android.net.Uri.encode(url))
    }

    /** Translates the text in place, so signed-in pages work. The page's text is sent to Google. */
    fun translateHere() {
        val w = _web ?: return
        if (!url.startsWith("http")) return
        val locale = java.util.Locale.getDefault()
        val code = if (locale.language == "zh") locale.toLanguageTag() else locale.language
        val page = url
        w.evaluateJavascript("""(()=>{const skip='script,style,noscript,textarea,input,select,code,pre,[contenteditable],[translate=no]';const w=document.createTreeWalker(document.body,4);const n=[];let t;while((t=w.nextNode())&&n.length<1500){const p=t.parentElement;if(p&&!p.closest(skip)&&/\p{L}/u.test(t.nodeValue)&&p.getClientRects().length)n.push(t);}window.__cometTr=n;return n.map(x=>x.nodeValue.replace(/\s+/g,' ').trim().slice(0,1000));})()""") { raw ->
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
                        val js = """(a=>{(window.__cometTr||[]).forEach((n,i)=>{if(a[i])n.nodeValue=n.nodeValue.match(/^\s*/)[0]+a[i]+n.nodeValue.match(/\s*${'$'}/)[0];});})""" + "(" + done.toString() + ")"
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
        c.outputStream.use { it.write(("q=" + java.net.URLEncoder.encode(lines.joinToString("\n"), "UTF-8")).toByteArray()) }
        val rows = org.json.JSONArray(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray(0)
        val out = (0 until rows.length()).joinToString("") { rows.getJSONArray(it).getString(0) }.split("\n")
        return if (out.size == lines.size) out else lines.map { "" }
    }

    /** Shows only the article. Running it again reloads the normal page. */
    fun readerMode() {
        _web?.evaluateJavascript(READER_JS, null)
    }

    fun print() {
        val w = _web ?: return
        try {
            val name = title.ifBlank { "Page" }
            ctx.getSystemService(PrintManager::class.java)
                .print(name, w.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
        } catch (_: Exception) {
        }
    }

    fun useDesktopSite(on: Boolean) {
        desktop = on
        val w = _web ?: return
        w.settings.userAgentString = if (on) DESKTOP_UA else mobileUa
        w.settings.useWideViewPort = true
        w.settings.loadWithOverviewMode = true
        // Load the address again instead of reloading, so a cached phone version isn't reused.
        if (!isStart && url.startsWith("http")) w.loadUrl(url)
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
        if (query.isEmpty()) endFind() else _web?.findAllAsync(query)
    }

    fun findNext(forward: Boolean) { _web?.findNext(forward) }

    fun endFind() {
        _web?.clearMatches()
        findIndex = 0
        findCount = 0
    }

    // ---- saved sign-ins ----------------------------------------------------------------------

    private fun setUpVault(w: WebView) {
        if (incognito) return // nothing is remembered in a private tab
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            try {
                WebViewCompat.addWebMessageListener(w, VaultScript.BRIDGE, setOf("*")) { _, message, origin, isMainFrame, _ ->
                    if (isMainFrame) onVaultMessage(message.data, origin)
                }
            } catch (_: Exception) {
                return
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                try { WebViewCompat.addDocumentStartJavaScript(w, VaultScript.JS, setOf("*")) } catch (_: Exception) { }
            }
        }
    }

    /** Messages from the page's own sign-in form. The site name comes from the browser, never from the page. */
    private fun onVaultMessage(raw: String?, from: Uri) {
        if (raw == null || raw.length > 4000 || !Settings.savePasswords) return
        val site = Vault.originOf(from.toString()) ?: return
        val o = try { JSONObject(raw) } catch (_: Exception) { return }
        when (o.optString("t")) {
            "form" -> {
                val saved = Vault.forOrigin(site)
                fillOffer = if (saved.isEmpty()) null else FillOffer(site, saved)
            }
            "submit" -> {
                val pass = o.optString("p").take(300)
                if (pass.isEmpty() || Vault.isNever(site)) return
                pendingLogin = PendingLogin(site, o.optString("u").take(300), pass, System.currentTimeMillis())
                checkLoginSoon(2500)
            }
        }
    }

    private val checkLogin = Runnable { checkLoginNow() }

    private fun checkLoginSoon(delayMs: Long) {
        main.removeCallbacks(checkLogin)
        main.postDelayed(checkLogin, delayMs)
    }

    /** Offers to save once the sign-in form is gone, which is how you can tell the sign-in worked. */
    private fun checkLoginNow() {
        val pl = pendingLogin ?: return
        val w = _web ?: return
        w.evaluateJavascript(
            "(function(){var a=document.querySelectorAll('input[type=password]');for(var i=0;i<a.length;i++){var r=a[i].getBoundingClientRect();if(r.width>0&&r.height>0)return 1}return 0})()"
        ) { r ->
            if (pendingLogin !== pl) return@evaluateJavascript
            if (r?.trim() == "0") {
                pendingLogin = null
                val status = Vault.compare(pl.origin, pl.user, pl.pass)
                if (status != Vault.Status.SAME) savePrompt = SavePrompt(pl.origin, pl.user, pl.pass, status == Vault.Status.UPDATE)
            } else if (System.currentTimeMillis() - pl.time > 60_000) {
                pendingLogin = null // the form is still there a minute later: the sign-in didn't work
            } else {
                checkLoginSoon(3000)
            }
        }
    }

    fun saveLogin() {
        val p = savePrompt ?: return
        Vault.save(p.origin, p.user, p.pass)
        savePrompt = null
    }

    fun neverSaveFor() {
        val p = savePrompt ?: return
        Vault.never(p.origin)
        savePrompt = null
    }

    /** Puts a saved sign-in into the form, but only on the site it was saved for. */
    fun fill(login: Vault.Login) {
        val w = _web ?: return
        if (Vault.originOf(url) != login.origin) return
        val pass = Vault.password(login) ?: return
        w.evaluateJavascript(
            "window.__cometFill&&window.__cometFill(" + JSONObject.quote(login.user) + "," + JSONObject.quote(pass) + ")",
            null,
        )
        fillOffer = null
    }

    // ---- memory ----------------------------------------------------------------------------

    /** Frees this tab's page. It stays in the tab list and loads again the next time it is shown. */
    fun unload() {
        val w = _web ?: return
        main.removeCallbacks(checkLogin)
        scanHandler.removeCallbacksAndMessages(null)
        restoreUrl = if (url.startsWith("http")) url else null
        capture()
        w.stopLoading()
        (w.parent as? ViewGroup)?.removeView(w)
        w.destroy()
        _web = null
        hasWeb = false
        canGoBack = false
        canGoForward = false
        progress = 100
        videos.clear(); seen.clear()
    }

    fun destroy() {
        main.removeCallbacks(checkLogin)
        scanHandler.removeCallbacksAndMessages(null)
        pendingLogin = null
        val w = _web ?: return
        w.stopLoading()
        (w.parent as? ViewGroup)?.removeView(w)
        w.destroy()
        _web = null
        hasWeb = false
    }
}

private const val READER_JS = """(function(){
  if (document.getElementById('comet-reader')) { location.reload(); return; }
  var size = function(e){ return e ? e.textContent.trim().length : 0; };
  var score = new Map(), total = 0, best = null;
  document.querySelectorAll('p').forEach(function(p){
    if (p.closest('nav,aside,footer,form')) return;
    var l = size(p), k = p.parentElement; total += l; score.set(k, (score.get(k) || 0) + l);
    if (!best || score.get(k) > score.get(best)) best = k;
  });
  var art = document.querySelector('[itemprop=articleBody]') || document.querySelector('article');
  var root = size(art) > 600 ? art : (best && score.get(best) > total / 2 ? best : document.querySelector('main') || document.body);
  var box = document.createElement('div'); box.id = 'comet-reader';
  box.style.cssText = 'max-width:42em;margin:0 auto;padding:20px;font:19px/1.65 serif;color:#222;background:#FAF8F3';
  var h = document.createElement('h1'); h.textContent = document.title; box.appendChild(h);
  root.querySelectorAll('h2,h3,p,pre,blockquote,ul,ol,figure,img').forEach(function(n){
    if (n.closest('nav,aside,footer,form')) return;
    var up = n.parentElement.closest('p,pre,blockquote,ul,ol,figure');
    if (up && root.contains(up)) return;
    var c = n.cloneNode(true);
    [c].concat(Array.from(c.querySelectorAll('*'))).forEach(function(e){ e.removeAttribute('style'); e.removeAttribute('class'); });
    if (c.tagName === 'IMG') c.style.maxWidth = '100%';
    c.querySelectorAll('img').forEach(function(i){ i.style.maxWidth = '100%'; });
    box.appendChild(c);
  });
  document.head.querySelectorAll('style,link[rel=stylesheet]').forEach(function(s){ s.remove(); });
  document.body.replaceChildren(box); document.body.style.cssText = 'margin:0;background:#FAF8F3'; scrollTo(0,0);
})();"""

private const val PULL_JS = """(function(){
  if (window.__cometPull) return; window.__cometPull = true;
  document.addEventListener('touchstart', function(e){
    var n = e.target, inside = false;
    while (n && n.nodeType === 1 && n !== document.body && n !== document.documentElement) {
      var s = getComputedStyle(n);
      if (s.touchAction === 'none' || n.tagName === 'IFRAME' || (/(auto|scroll)/.test(s.overflowY) && n.scrollHeight > n.clientHeight)) { inside = true; break; }
      n = n.parentElement;
    }
    CometPull.set(inside);
  }, { capture: true, passive: true });
})();"""
