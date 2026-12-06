package com.xdm.app.browser

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xdm.app.DownloadHub
import java.io.File

/** Owns the tabs. Lives as long as the activity; downloads live in DownloadHub and outlast it. */
class BrowserHost(
    val activity: ComponentActivity,
    private val downloadDir: File,
) {
    val tabs = mutableStateListOf<BrowserTab>()
    var currentIndex by mutableIntStateOf(0)
    var customView by mutableStateOf<View?>(null)
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var counter = 0

    val current: BrowserTab get() = tabs[currentIndex.coerceIn(0, tabs.lastIndex)]

    init { newTab() }

    fun nextTabId() = counter++

    fun newTab(input: String? = null): BrowserTab {
        val tab = BrowserTab(activity, this)
        tabs.add(tab)
        currentIndex = tabs.lastIndex
        if (input.isNullOrBlank()) tab.showStart() else tab.load(input)
        return tab
    }

    fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        tabs.removeAt(index).destroy()
        if (index < currentIndex) currentIndex--
        if (tabs.isEmpty()) newTab() else if (currentIndex > tabs.lastIndex) currentIndex = tabs.lastIndex
    }

    fun destroyAll() { tabs.forEach { it.destroy() } }

    /** Address bar submit. */
    fun go(input: String) {
        if (input.trim().startsWith("magnet:", true)) onMagnet(input.trim()) else current.load(input)
    }

    fun onDownload(req: DownloadRequest) {
        DownloadHub.add(activity, req.url, downloadDir, 16, req.headers, req.fileName)
        Toast.makeText(activity, "Downloading ${req.fileName}", Toast.LENGTH_SHORT).show()
    }

    fun onMagnet(uri: String) {
        DownloadHub.add(activity, uri, downloadDir, 16)
        Toast.makeText(activity, "Torrent added", Toast.LENGTH_SHORT).show()
    }

    fun openExternal(uri: Uri) {
        try { activity.startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (_: ActivityNotFoundException) { }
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

    fun clearData() {
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        tabs.forEach { it.web.clearCache(true); it.web.clearHistory() }
        Toast.makeText(activity, "Browsing data cleared", Toast.LENGTH_SHORT).show()
    }

    /** Links opened from other apps, magnet links, and text shared to Maxx. */
    fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data?.let { open(it.toString()) }
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let { text ->
                val first = text.trim().split(Regex("\\s+"))
                    .firstOrNull { it.startsWith("http", true) || it.startsWith("magnet:", true) }
                open(first ?: text.trim())
            }
        }
    }

    private fun open(input: String) {
        if (input.startsWith("magnet:", true)) { onMagnet(input); return }
        val blank = tabs.singleOrNull()?.takeIf { it.isStart }
        if (blank != null) blank.load(input) else newTab(input)
    }
}
