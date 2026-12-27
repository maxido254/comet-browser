package com.xdm.app.browser

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import org.json.JSONArray
import org.json.JSONObject
import android.content.Intent
import android.net.Uri
import android.view.View
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import com.xdm.app.DownloadHub
import com.xdm.app.Settings

/** Owns the tabs. Lives as long as the activity; downloads live in DownloadHub and outlast it. */
private const val MAX_SAVED_TABS = 100

class BrowserHost(val activity: ComponentActivity) {
    val tabs = mutableStateListOf<BrowserTab>()
    var currentIndex by mutableIntStateOf(0)
    var customView by mutableStateOf<View?>(null)
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var counter = 0
    private var warnedNoIsolation = false

    // ---- things the browser screen shows on top of the page ----
    /** A site asking for the camera, microphone or location. */
    class SitePrompt(val site: String, val what: String, val allow: () -> Unit, val block: () -> Unit, val cancel: () -> Unit)
    var sitePrompt by mutableStateOf<SitePrompt?>(null)

    /** A long press on a link or picture. */
    class LinkMenu(val tab: BrowserTab, val link: String?, val image: String?)
    var linkMenu by mutableStateOf<LinkMenu?>(null)

    /** A site that wants a username and password (basic sign-in). */
    class SignInRequest(val handler: HttpAuthHandler, val site: String, val realm: String)
    var signIn by mutableStateOf<SignInRequest?>(null)

    /** Recently closed tabs, newest first, so one tap brings a tab back. */
    private val closedTabs = ArrayDeque<Pair<String, String>>()
    var closedCount by mutableIntStateOf(0)
        private set
    /** The tab that was just closed, for the "Undo" bar on the tabs screen. */
    var justClosed by mutableStateOf<Pair<String, String>?>(null)

    private val saveHandler = Handler(Looper.getMainLooper())
    private val saveTask = Runnable { saveSession() }

    private var afterAndroidPermission: ((Map<String, Boolean>) -> Unit)? = null
    private val androidPermission = activity.registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val f = afterAndroidPermission
        afterAndroidPermission = null
        f?.invoke(result)
    }

    /** Hands the picked files back to the page that asked for them. */
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val fileLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        fileCallback?.onReceiveValue(
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        )
        fileCallback = null
    }

    val current: BrowserTab get() = tabs[currentIndex.coerceIn(0, tabs.lastIndex)]

    init {
        // An incognito profile left over from a crash or a force-stop must not survive.
        deleteIncognitoProfile()
        if (!restoreSession()) newTab()
    }

    private val sessionPrefs get() = activity.getSharedPreferences("comet_session", android.content.Context.MODE_PRIVATE)

    /** Called whenever a tab changes. Writes the list a moment later, so quick bursts cost one write. */
    fun sessionChanged() {
        saveHandler.removeCallbacks(saveTask)
        saveHandler.postDelayed(saveTask, 1200)
    }

    /**
     * Remembers every open tab (address and title) so the next start picks up where the person left off.
     * Private tabs are never written down.
     */
    fun saveSession() {
        saveHandler.removeCallbacks(saveTask)
        val normal = tabs.filter { !it.incognito }
        val arr = JSONArray()
        normal.takeLast(MAX_SAVED_TABS).forEach { t ->
            arr.put(JSONObject().put("u", if (t.url.startsWith("http")) t.url else "").put("t", t.title).also { t.writeState(it) })
        }
        val cur = tabs.getOrNull(currentIndex)
        val at = normal.takeLast(MAX_SAVED_TABS).indexOf(cur).let { if (it < 0) arr.length() - 1 else it }
        sessionPrefs.edit()
            .putString("tabs2", if (Settings.clearOnExit) "[]" else arr.toString())
            .putInt("index2", at.coerceAtLeast(0))
            .apply()
    }

    /** Brings the tabs back without loading them. Each loads when it is first shown. */
    private fun restoreSession(): Boolean {
        if (Settings.clearOnExit) return false
        return try {
            val saved = sessionPrefs.getString("tabs2", null)
            val list = mutableListOf<Pair<String, String>>()
            if (saved != null) {
                val arr = JSONArray(saved)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(o.optString("u") to o.optString("t"))
                }
            } else {
                // Saved by an older version: addresses only.
                val old = JSONArray(sessionPrefs.getString("tabs", "[]") ?: "[]")
                for (i in 0 until old.length()) list.add(old.getString(i) to "")
            }
            if (list.isEmpty()) return false
            list.forEachIndexed { i, (u, t) ->
                val tab = BrowserTab(activity, this, false)
                tab.restore(u, t)
                if (saved != null) tab.readState(JSONArray(saved).getJSONObject(i))
                tabs.add(tab)
            }
            currentIndex = sessionPrefs.getInt("index2", sessionPrefs.getInt("index", 0)).coerceIn(0, tabs.lastIndex)
            true
        } catch (_: Exception) {
            tabs.clear()
            false
        }
    }

    fun nextTabId() = counter++

    fun applyDarkToAll() { tabs.forEach { it.applyDark() } }
    fun applyPrivacyToAll() { tabs.forEach { it.applyPrivacy() } }

    /**
     * Opens a tab. With [background] the new tab waits in the list and the person stays where they are
     * (it only loads when they open it).
     */
    fun newTab(input: String? = null, incognito: Boolean = false, background: Boolean = false): BrowserTab {
        // The tab being left counts as just used, so it is never the one freed to make room (a pop-up
        // sign-in still needs the page that opened it).
        tabs.getOrNull(currentIndex)?.lastUsed = System.currentTimeMillis()
        val tab = BrowserTab(activity, this, incognito)
        tabs.add(tab)
        if (!background) currentIndex = tabs.lastIndex
        if (incognito && !tab.isolated && !warnedNoIsolation) {
            warnedNoIsolation = true
            Toast.makeText(activity, "Incognito: Comet won\u2019t save your history, cookies or passwords.", Toast.LENGTH_LONG).show()
        }
        when {
            input.isNullOrBlank() -> tab.showStart()
            background -> {
                val address = Omnibox.resolve(input)
                tab.restore(address, android.net.Uri.parse(address).host ?: "")
            }
            else -> tab.load(input)
        }
        trim()
        sessionChanged()
        return tab
    }

    /** Switches to a tab and gives memory back from tabs nobody has looked at for a while. */
    fun select(index: Int) {
        if (index !in tabs.indices) return
        currentIndex = index
        tabs[index].lastUsed = System.currentTimeMillis()
        trim()
        sessionChanged()
    }

    /**
     * Keeps the tab being used and the three used most recently; older background tabs let go of their
     * page (they stay in the list and reload when opened). [aggressive] is used when Android is short on memory.
     */
    fun trim(aggressive: Boolean = false) {
        val cur = tabs.getOrNull(currentIndex)
        cur?.lastUsed = System.currentTimeMillis()
        val keep = if (aggressive) 0 else 3
        tabs.filter { it !== cur && it.hasWeb && !it.incognito }
            .sortedByDescending { it.lastUsed }
            .drop(keep)
            .forEach { it.unload() }
    }

    fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        val closed = tabs.removeAt(index)
        if (!closed.incognito && closed.url.startsWith("http")) {
            val entry = closed.url to closed.title
            closedTabs.addFirst(entry)
            while (closedTabs.size > 15) closedTabs.removeLast()
            closedCount = closedTabs.size
            justClosed = entry
        }
        closed.destroy()
        if (index < currentIndex) currentIndex--
        if (closed.incognito && tabs.none { it.incognito }) deleteIncognitoProfile()
        if (tabs.isEmpty()) newTab() else if (currentIndex > tabs.lastIndex) currentIndex = tabs.lastIndex
        sessionChanged()
    }

    /** Brings back the tab that was closed last. Returns false when there is none. */
    fun reopenClosed(): Boolean {
        val c = closedTabs.removeFirstOrNull() ?: return false
        closedCount = closedTabs.size
        justClosed = null
        val tab = BrowserTab(activity, this, false)
        tab.restore(c.first, c.second)
        tabs.add(tab)
        currentIndex = tabs.lastIndex
        trim()
        sessionChanged()
        return true
    }

    /** A tab's renderer died. Put a fresh tab in its place and load the same page. */
    fun recover(dead: BrowserTab) {
        val i = tabs.indexOf(dead)
        if (i < 0) return
        val address = dead.url
        val fresh = BrowserTab(activity, this, dead.incognito)
        tabs[i] = fresh
        dead.destroy()
        if (address.startsWith("http")) fresh.load(address) else fresh.showStart()
        Toast.makeText(activity, "That page ran into a problem, so Comet reloaded it.", Toast.LENGTH_SHORT).show()
    }

    /** Removes cookies, site storage, cache and history. Used by "Clear data when Comet closes". */
    private fun wipeBrowsingData() {
        try {
            android.webkit.CookieManager.getInstance().removeAllCookies(null)
            android.webkit.CookieManager.getInstance().flush()
            android.webkit.WebStorage.getInstance().deleteAllData()
            tabs.firstOrNull { it.hasWeb }?.web?.clearCache(true)
            com.xdm.app.Library.clearHistory()
        } catch (_: Exception) {
        }
    }

    fun destroyAll() {
        saveHandler.removeCallbacks(saveTask)
        if (Settings.clearOnExit) wipeBrowsingData()
        tabs.forEach { it.destroy() }
        deleteIncognitoProfile()
    }

    /** Removes the cookies, storage and cache of every incognito tab. Only works once no tab uses it. */
    private fun deleteIncognitoProfile() {
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance().deleteProfile(INCOGNITO_PROFILE)
            }
        } catch (_: Exception) {
            // Not present, or still in use. Either way there is nothing more to do.
        }
    }

    /** Address bar submit. */
    fun go(input: String) {
        if (input.trim().startsWith("magnet:", true)) onMagnet(input.trim(), current.incognito) else current.load(input)
    }

    fun onDownload(req: DownloadRequest) {
        val isTorrent = req.mime.equals("application/x-bittorrent", ignoreCase = true) ||
            req.fileName.endsWith(".torrent", ignoreCase = true)
        if (isTorrent) {
            DownloadHub.addTorrentFromUrl(req.url, req.headers, req.incognito)
            Toast.makeText(activity, "Adding torrent", Toast.LENGTH_SHORT).show()
        } else {
            DownloadHub.add(req.url, Settings.defaultConnections, req.headers, req.fileName, req.incognito)
            Toast.makeText(activity, "Downloading ${req.fileName}", Toast.LENGTH_SHORT).show()
        }
    }

    fun onMagnet(uri: String, incognito: Boolean = false) {
        DownloadHub.add(uri, 16, incognito = incognito)
        Toast.makeText(activity, "Torrent added", Toast.LENGTH_SHORT).show()
    }

    fun openExternal(uri: Uri) {
        try { activity.startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (_: ActivityNotFoundException) { }
    }

    /** Called when a page wants a file. Returns true because Comet shows the picker itself. */
    fun chooseFile(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        fileCallback?.onReceiveValue(null) // a page asking twice cancels its first request
        fileCallback = callback
        try {
            fileLauncher.launch(params.createIntent())
        } catch (_: Exception) {
            fileCallback = null
            callback.onReceiveValue(null)
            Toast.makeText(activity, "Couldn\u2019t open your files. Please try again.", Toast.LENGTH_SHORT).show()
        }
        return true
    }

    fun showCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        customCallback = callback
        customView = view
    }

    fun hideCustomView() {
        customView = null
        customCallback?.onCustomViewHidden()
        customCallback = null
    }

    fun shareCurrent() {
        val tab = current
        if (tab.isStart) return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, tab.url)
        }
        activity.startActivity(Intent.createChooser(send, "Share link"))
    }

    /** Clears normal browsing data. Incognito tabs keep their own, separate store. */
    fun clearData(history: Boolean = true, cookies: Boolean = true, cache: Boolean = true) {
        if (cookies) {
            CookieManager.getInstance().removeAllCookies(null)
            WebStorage.getInstance().deleteAllData()
        }
        val loaded = tabs.filter { !it.incognito && it.hasWeb }
        if (cache) loaded.forEach { it.web.clearCache(true) }
        if (history) {
            com.xdm.app.Library.clearHistory()
            loaded.forEach { it.web.clearHistory() }
        }
        Toast.makeText(activity, "Done. Your browsing data is cleared.", Toast.LENGTH_SHORT).show()
    }

    fun applyTextSizeToAll() { tabs.forEach { it.applyTextSize() } }

    // ---- links, pictures and sign-in prompts ----

    fun showLinkMenu(tab: BrowserTab, link: String?, image: String?) { linkMenu = LinkMenu(tab, link, image) }

    fun askSignIn(handler: HttpAuthHandler, site: String, realm: String) {
        signIn?.handler?.cancel()
        signIn = SignInRequest(handler, site, realm)
    }

    // ---- camera, microphone and location ----

    /** "https://example.com" for an address, or null for pages that must not get these (plain http). */
    private fun siteOf(address: String?): String? {
        return try {
            val u = android.net.Uri.parse(address ?: return null)
            val host = u.host?.lowercase() ?: return null
            val secure = u.scheme.equals("https", true) || host == "localhost"
            if (!secure) null else (u.scheme!!.lowercase() + "://" + host + (if (u.port > 0 && u.port != 443 && u.port != 80) ":${u.port}" else ""))
        } catch (_: Exception) {
            null
        }
    }

    private fun safely(block: () -> Unit) { try { block() } catch (_: Exception) { } }

    private fun showSitePrompt(site: String, what: String, allow: () -> Unit, block: () -> Unit, cancel: () -> Unit) {
        sitePrompt?.cancel?.invoke()
        sitePrompt = SitePrompt(
            site.substringAfter("://"), what,
            allow = { sitePrompt = null; allow() },
            block = { sitePrompt = null; block() },
            cancel = cancel,
        )
    }

    private var promptOwner: Any? = null

    fun askPermission(tab: BrowserTab, request: PermissionRequest) {
        val site = siteOf(request.origin.toString())
        if (site == null) { safely { request.deny() }; return }
        val grant = mutableListOf<String>()
        val kinds = mutableListOf<SitePerms.Kind>()
        for (r in request.resources) when (r) {
            PermissionRequest.RESOURCE_VIDEO_CAPTURE -> { grant += r; kinds += SitePerms.Kind.CAMERA }
            PermissionRequest.RESOURCE_AUDIO_CAPTURE -> { grant += r; kinds += SitePerms.Kind.MIC }
            PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> grant += r // lets protected video play
        }
        if (grant.isEmpty()) { safely { request.deny() }; return }
        if (kinds.isEmpty()) { safely { request.grant(grant.toTypedArray()) }; return }

        val remembered = if (tab.incognito) emptyList() else kinds.map { SitePerms.get(site, it) }
        when {
            remembered.any { it == false } -> safely { request.deny() }
            remembered.isNotEmpty() && remembered.all { it == true } -> grantWithAndroid(request, grant, kinds)
            else -> {
                promptOwner = request
                val what = "use your " + kinds.joinToString(" and ") { it.noun }
                showSitePrompt(
                    site, what,
                    allow = {
                        if (!tab.incognito) kinds.forEach { SitePerms.set(site, it, true) }
                        grantWithAndroid(request, grant, kinds)
                    },
                    block = {
                        if (!tab.incognito) kinds.forEach { SitePerms.set(site, it, false) }
                        safely { request.deny() }
                    },
                    cancel = { safely { request.deny() } },
                )
            }
        }
    }

    fun cancelPermission(request: PermissionRequest) {
        if (promptOwner === request) { promptOwner = null; sitePrompt = null }
    }

    private fun grantWithAndroid(request: PermissionRequest, grant: List<String>, kinds: List<SitePerms.Kind>) {
        val needed = kinds.mapNotNull {
            when (it) {
                SitePerms.Kind.CAMERA -> Manifest.permission.CAMERA
                SitePerms.Kind.MIC -> Manifest.permission.RECORD_AUDIO
                else -> null
            }
        }.filter { activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) { safely { request.grant(grant.toTypedArray()) }; return }
        afterAndroidPermission = { result ->
            if (needed.all { result[it] == true }) safely { request.grant(grant.toTypedArray()) }
            else {
                Toast.makeText(activity, "Allow it in Android settings to use this.", Toast.LENGTH_LONG).show()
                safely { request.deny() }
            }
        }
        try { androidPermission.launch(needed.toTypedArray()) } catch (_: Exception) { safely { request.deny() } }
    }

    private var promptCallback: GeolocationPermissions.Callback? = null

    fun askLocation(tab: BrowserTab, origin: String, callback: GeolocationPermissions.Callback) {
        val site = siteOf(origin)
        if (site == null) { safely { callback.invoke(origin, false, false) }; return }
        val remembered = if (tab.incognito) null else SitePerms.get(site, SitePerms.Kind.LOCATION)
        fun useLocation() {
            val perm = Manifest.permission.ACCESS_FINE_LOCATION
            val coarse = Manifest.permission.ACCESS_COARSE_LOCATION
            val ok = activity.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED ||
                activity.checkSelfPermission(coarse) == PackageManager.PERMISSION_GRANTED
            if (ok) { safely { callback.invoke(origin, true, false) }; return }
            afterAndroidPermission = { result ->
                val granted = result.values.any { it }
                if (!granted) Toast.makeText(activity, "Allow location in Android settings to use this.", Toast.LENGTH_LONG).show()
                safely { callback.invoke(origin, granted, false) }
            }
            try { androidPermission.launch(arrayOf(perm, coarse)) } catch (_: Exception) { safely { callback.invoke(origin, false, false) } }
        }
        when (remembered) {
            false -> safely { callback.invoke(origin, false, false) }
            true -> useLocation()
            null -> {
                promptCallback = callback
                showSitePrompt(
                    site, "know your location",
                    allow = { if (!tab.incognito) SitePerms.set(site, SitePerms.Kind.LOCATION, true); useLocation() },
                    block = {
                        if (!tab.incognito) SitePerms.set(site, SitePerms.Kind.LOCATION, false)
                        safely { callback.invoke(origin, false, false) }
                    },
                    cancel = { safely { callback.invoke(origin, false, false) } },
                )
            }
        }
    }

    fun cancelLocation() {
        if (promptCallback != null) { promptCallback = null; sitePrompt = null }
    }

    /** Links opened from other apps, magnet links, .torrent files, and text shared to Comet. */
    fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data?.let { uri ->
                when (uri.scheme?.lowercase()) {
                    "content", "file" -> {
                        DownloadHub.addTorrentFromUri(uri)
                        Toast.makeText(activity, "Adding torrent", Toast.LENGTH_SHORT).show()
                    }
                    else -> open(uri.toString())
                }
            }
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let { text ->
                val first = text.trim().split(Regex("\\s+"))
                    .firstOrNull { it.startsWith("http", true) || it.startsWith("magnet:", true) }
                open(first ?: text.trim())
            }
        }
    }

    private fun open(input: String) {
        if (input.startsWith("magnet:", true)) { onMagnet(input); return }
        val blank = tabs.singleOrNull()?.takeIf { it.isStart && !it.incognito }
        if (blank != null) blank.load(input) else newTab(input)
    }
}
