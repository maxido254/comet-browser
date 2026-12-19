package com.xdm.app.browser

import android.content.ActivityNotFoundException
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
class BrowserHost(val activity: ComponentActivity) {
    val tabs = mutableStateListOf<BrowserTab>()
    var currentIndex by mutableIntStateOf(0)
    var customView by mutableStateOf<View?>(null)
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var counter = 0
    private var warnedNoIsolation = false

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

    /** Remembers the open tabs so the next start picks up where the person left off. */
    fun saveSession() {
        val open = tabs.filter { !it.incognito && it.url.startsWith("http") }
        val arr = org.json.JSONArray()
        open.forEach { arr.put(it.url) }
        val cur = tabs.getOrNull(currentIndex)
        sessionPrefs.edit()
            .putString("tabs", if (Settings.clearOnExit) "[]" else arr.toString())
            .putInt("index", open.indexOf(cur).coerceAtLeast(0))
            .apply()
    }

    private fun restoreSession(): Boolean {
        return try {
            val arr = org.json.JSONArray(sessionPrefs.getString("tabs", "[]") ?: "[]")
            if (arr.length() == 0 || Settings.clearOnExit) return false
            for (i in 0 until minOf(arr.length(), 12)) newTab(arr.getString(i))
            currentIndex = sessionPrefs.getInt("index", 0).coerceIn(0, tabs.lastIndex)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun nextTabId() = counter++

    fun applyDarkToAll() { tabs.forEach { it.applyDark() } }
    fun applyPrivacyToAll() { tabs.forEach { it.applyPrivacy() } }

    fun newTab(input: String? = null, incognito: Boolean = false): BrowserTab {
        val tab = BrowserTab(activity, this, incognito)
        tabs.add(tab)
        currentIndex = tabs.lastIndex
        if (incognito && !tab.isolated && !warnedNoIsolation) {
            warnedNoIsolation = true
            Toast.makeText(
                activity,
                "History is not saved.",
                Toast.LENGTH_LONG,
            ).show()
        }
        if (input.isNullOrBlank()) tab.showStart() else tab.load(input)
        return tab
    }

    fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        val closed = tabs.removeAt(index)
        closed.destroy()
        if (index < currentIndex) currentIndex--
        if (closed.incognito && tabs.none { it.incognito }) deleteIncognitoProfile()
        if (tabs.isEmpty()) newTab() else if (currentIndex > tabs.lastIndex) currentIndex = tabs.lastIndex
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
        Toast.makeText(activity, "A page stopped working and was reloaded.", Toast.LENGTH_SHORT).show()
    }

    /** Removes cookies, site storage, cache and history. Used by "Clear data when Comet closes". */
    private fun wipeBrowsingData() {
        try {
            android.webkit.CookieManager.getInstance().removeAllCookies(null)
            android.webkit.CookieManager.getInstance().flush()
            android.webkit.WebStorage.getInstance().deleteAllData()
            tabs.firstOrNull()?.web?.clearCache(true)
            com.xdm.app.Library.clearHistory()
        } catch (_: Exception) {
        }
    }

    fun destroyAll() {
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
            Toast.makeText(activity, "No file picker available", Toast.LENGTH_SHORT).show()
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
    fun clearData() {
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        tabs.filter { !it.incognito }.forEach { it.web.clearCache(true); it.web.clearHistory() }
        Toast.makeText(activity, "Browsing data cleared", Toast.LENGTH_SHORT).show()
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
