package com.xdm.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.xdm.app.browser.AdBlocker
import com.xdm.app.browser.BrowserHost
import com.xdm.app.browser.BrowserTab
import java.io.File
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var host: BrowserHost

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Maxx")
        host = BrowserHost(this, dir)
        if (savedInstanceState == null) host.handleIntent(intent)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface { App(host, dir) { finish() } }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        host.handleIntent(intent)
    }

    override fun onDestroy() {
        host.destroyAll()
        super.onDestroy()
    }
}

private enum class Page { BROWSER, TABS, DOWNLOADS }

@Composable
private fun App(host: BrowserHost, dir: File, exit: () -> Unit) {
    var page by remember { mutableStateOf(Page.BROWSER) }
    val tab = host.current

    BackHandler {
        when {
            host.customView != null -> host.hideCustomView()
            page != Page.BROWSER -> page = Page.BROWSER
            tab.canGoBack -> tab.web.goBack()
            host.tabs.size > 1 -> host.closeTab(host.currentIndex)
            else -> exit()
        }
    }

    Box(Modifier.fillMaxSize()) {
        when (page) {
            Page.BROWSER -> BrowserPage(
                host, tab,
                onTabs = { page = Page.TABS },
                onDownloads = { page = Page.DOWNLOADS },
            )
            Page.TABS -> TabsPage(host) { page = Page.BROWSER }
            Page.DOWNLOADS -> DownloadsPage(dir) { page = Page.BROWSER }
        }
        host.customView?.let { v ->
            AndroidView(factory = { v }, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun BrowserPage(host: BrowserHost, tab: BrowserTab, onTabs: () -> Unit, onDownloads: () -> Unit) {
    val focus = LocalFocusManager.current
    var text by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var adBlock by remember { mutableStateOf(AdBlocker.enabled) }
    val downloads by DownloadHub.items.collectAsState()
    val active = downloads.count { it.state == DownloadHub.State.RUNNING }
    val shown = if (editing) text else if (tab.isStart) "" else tab.url

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        OutlinedTextField(
            value = shown,
            onValueChange = { text = it; editing = true },
            singleLine = true,
            placeholder = { Text("Search or enter address") },
            shape = RoundedCornerShape(26.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, keyboardType = KeyboardType.Uri),
            keyboardActions = KeyboardActions(onGo = {
                host.go(text); editing = false; focus.clearFocus()
            }),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .onFocusChanged { f ->
                    if (f.isFocused && !editing) {
                        text = if (tab.isStart) "" else tab.url
                        editing = true
                    } else if (!f.isFocused) {
                        editing = false
                    }
                },
        )
        if (tab.progress < 100) {
            LinearProgressIndicator(progress = { tab.progress / 100f }, modifier = Modifier.fillMaxWidth())
        } else {
            Spacer(Modifier.height(4.dp))
        }

        Box(Modifier.weight(1f)) { WebHost(tab) }

        Row(
            Modifier.fillMaxWidth().navigationBarsPadding(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarButton("‹", enabled = tab.canGoBack) { tab.web.goBack() }
            BarButton("›", enabled = tab.canGoForward) { tab.web.goForward() }
            BarButton(if (tab.progress < 100) "✕" else "↻") { tab.reloadOrStop() }
            BarButton("${host.tabs.size}", onClick = onTabs)
            BarButton(if (active > 0) "↓$active" else "↓", onClick = onDownloads)
            Box(Modifier.weight(1f)) {
                TextButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("⋮", fontSize = 22.sp)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("${tab.blocked} blocked on this page") },
                        onClick = {},
                        enabled = false,
                    )
                    DropdownMenuItem(text = { Text("New tab") }, onClick = { menu = false; host.newTab() })
                    DropdownMenuItem(
                        text = { Text((if (tab.desktop) "✓ " else "") + "Desktop site") },
                        onClick = { menu = false; tab.setDesktop(!tab.desktop) },
                    )
                    DropdownMenuItem(
                        text = { Text((if (adBlock) "✓ " else "") + "Block ads and trackers") },
                        onClick = {
                            menu = false
                            adBlock = !adBlock
                            AdBlocker.enabled = adBlock
                            if (!tab.isStart) tab.web.reload()
                        },
                    )
                    DropdownMenuItem(text = { Text("Share link") }, onClick = { menu = false; host.shareCurrent() })
                    DropdownMenuItem(text = { Text("Clear browsing data") }, onClick = { menu = false; host.clearData() })
                }
            }
        }
    }
}

@Composable
private fun RowScope.BarButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.weight(1f)) {
        Text(label, fontSize = 22.sp)
    }
}

/** Hosts a tab's WebView. The WebView outlives this composable, so it is moved, never recreated. */
@Composable
private fun WebHost(tab: BrowserTab) {
    AndroidView(
        factory = { FrameLayout(it) },
        update = { container ->
            if (container.getChildAt(0) !== tab.web) {
                container.removeAllViews()
                (tab.web.parent as? ViewGroup)?.removeView(tab.web)
                container.addView(
                    tab.web,
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
            }
        },
        onRelease = { it.removeAllViews() },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun TabsPage(host: BrowserHost, onDone: () -> Unit) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${host.tabs.size} tabs", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            Button(onClick = { host.newTab(); onDone() }) { Text("New tab") }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(host.tabs, key = { _, t -> t.id }) { i, t ->
                Card(onClick = { host.currentIndex = i; onDone() }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                t.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontWeight = if (i == host.currentIndex) FontWeight.Bold else FontWeight.Normal,
                            )
                            Text(
                                if (t.isStart) "Start page" else t.url,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        TextButton(onClick = { host.closeTab(i) }) { Text("Close") }
                    }
                }
            }
        }
        TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Done") }
    }
}

@Composable
private fun DownloadsPage(dir: File, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val items by DownloadHub.items.collectAsState()
    var link by remember { mutableStateOf("") }
    var connections by remember { mutableFloatStateOf(16f) }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Downloads", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Back to browser") }
        }
        OutlinedTextField(
            value = link,
            onValueChange = { link = it },
            label = { Text("Link or magnet") },
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Connections per download: ${connections.toInt()}")
        Slider(value = connections, onValueChange = { connections = it }, valueRange = 1f..32f)
        Button(
            onClick = { DownloadHub.add(ctx, link, dir, connections.toInt()); link = "" },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Download") }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items.reversed(), key = { it.id }) { DownloadRow(it, ctx, dir) }
        }
    }
}

@Composable
private fun DownloadRow(item: DownloadHub.Item, ctx: android.content.Context, dir: File) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            val p = if (item.total > 0) item.done.toFloat() / item.total else 0f
            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
            val peers = if (item.kind == DownloadHub.Kind.TORRENT) " · ${item.peers} peers" else ""
            Text(
                "${size(item.done)} of ${size(item.total)} · ${size(item.speed)}/s$peers",
                style = MaterialTheme.typography.bodySmall,
            )
            when (item.state) {
                DownloadHub.State.RUNNING ->
                    TextButton(onClick = { DownloadHub.pause(item.id) }) { Text("Pause") }
                DownloadHub.State.PAUSED, DownloadHub.State.FAILED ->
                    TextButton(onClick = { DownloadHub.resume(ctx, item.id, dir) }) { Text("Resume") }
                DownloadHub.State.DONE -> Text("Finished")
            }
            item.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun size(b: Long): String {
    if (b <= 0) return "0 B"
    val u = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = b.toDouble()
    var i = 0
    while (v >= 1024 && i < u.lastIndex) { v /= 1024; i++ }
    return String.format(Locale.US, "%.1f %s", v, u[i])
}
