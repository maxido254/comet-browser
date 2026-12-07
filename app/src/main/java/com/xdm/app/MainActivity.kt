package com.xdm.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.xdm.app.browser.AdBlocker
import com.xdm.app.browser.BrowserHost
import com.xdm.app.browser.BrowserTab
import com.xdm.app.browser.Suggest
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

private const val CREDITS = "Created and designed by Maxx and Knight"

class MainActivity : ComponentActivity() {
    private lateinit var host: BrowserHost

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Comet")
        Settings.init(this)
        AdBlocker.init(this)
        Library.init(this)
        DownloadHub.init(this, dir)
        host = BrowserHost(this)
        if (savedInstanceState == null) host.handleIntent(intent)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface {
                    var splash by rememberSaveable { mutableStateOf(true) }
                    if (splash) Splash { splash = false } else App(host) { finish() }
                }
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

private enum class Page { BROWSER, TABS, DOWNLOADS, BOOKMARKS, HISTORY, SETTINGS, ABOUT }

// ---- splash ------------------------------------------------------------------------------

@Composable
private fun Splash(onDone: () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(700), label = "splash")
    LaunchedEffect(Unit) {
        shown = true
        delay(1900)
        onDone()
    }
    Box(Modifier.fillMaxSize().background(Color.White).systemBarsPadding()) {
        Image(
            painter = painterResource(R.drawable.comet_logo),
            contentDescription = "Comet",
            contentScale = ContentScale.Fit,
            modifier = Modifier.align(Alignment.Center).fillMaxWidth(0.62f).alpha(alpha),
        )
        Text(
            CREDITS,
            color = Color(0xFF5B6B84),
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp).alpha(alpha),
        )
    }
}

// ---- app shell ---------------------------------------------------------------------------

@Composable
private fun App(host: BrowserHost, exit: () -> Unit) {
    var page by remember { mutableStateOf(Page.BROWSER) }
    var finding by remember { mutableStateOf(false) }
    val tab = host.current
    val activity = LocalContext.current as ComponentActivity

    // Incognito tabs hide themselves from screenshots and the recent-apps view.
    SideEffect {
        if (tab.incognito) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    LaunchedEffect(tab) { finding = false }

    BackHandler {
        when {
            host.customView != null -> host.hideCustomView()
            finding -> { tab.endFind(); finding = false }
            page != Page.BROWSER -> page = Page.BROWSER
            tab.canGoBack -> tab.web.goBack()
            host.tabs.size > 1 -> host.closeTab(host.currentIndex)
            else -> exit()
        }
    }

    Box(Modifier.fillMaxSize()) {
        when (page) {
            Page.BROWSER -> BrowserPage(
                host, tab, finding,
                onFinding = { finding = it },
                onTabs = { page = Page.TABS },
                onDownloads = { page = Page.DOWNLOADS },
                onBookmarks = { page = Page.BOOKMARKS },
                onHistory = { page = Page.HISTORY },
                onSettings = { page = Page.SETTINGS },
                onAbout = { page = Page.ABOUT },
            )
            Page.TABS -> TabsPage(host) { page = Page.BROWSER }
            Page.DOWNLOADS -> DownloadsPage { page = Page.BROWSER }
            Page.BOOKMARKS -> LibraryPage(
                title = "Bookmarks",
                entries = Library.bookmarks,
                emptyText = "No bookmarks yet. Open the ⋮ menu on a page and choose Add bookmark.",
                actionLabel = "Remove",
                onAction = { Library.removeBookmark(it) },
                clearAll = null,
                onOpen = { host.go(it); page = Page.BROWSER },
                onBack = { page = Page.BROWSER },
            )
            Page.HISTORY -> LibraryPage(
                title = "History",
                entries = Library.history,
                emptyText = "Nothing here yet. Pages you visit in normal tabs show up here.",
                actionLabel = "Delete",
                onAction = { Library.removeHistory(it) },
                clearAll = { Library.clearHistory() },
                onOpen = { host.go(it); page = Page.BROWSER },
                onBack = { page = Page.BROWSER },
            )
            Page.SETTINGS -> SettingsPage(host) { page = Page.BROWSER }
            Page.ABOUT -> AboutPage { page = Page.BROWSER }
        }
        host.customView?.let { v ->
            AndroidView(factory = { v }, modifier = Modifier.fillMaxSize())
        }
    }
}

// ---- browser -----------------------------------------------------------------------------

@Composable
private fun BrowserPage(
    host: BrowserHost,
    tab: BrowserTab,
    finding: Boolean,
    onFinding: (Boolean) -> Unit,
    onTabs: () -> Unit,
    onDownloads: () -> Unit,
    onBookmarks: () -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit,
    onAbout: () -> Unit,
) {
    val focus = LocalFocusManager.current
    var text by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf(emptyList<String>()) }
    val downloads by DownloadHub.items.collectAsState()
    val active = downloads.count { it.state == DownloadHub.State.RUNNING || it.state == DownloadHub.State.QUEUED }
    val shown = if (editing) text else if (tab.isStart) "" else tab.url
    val bookmarked = !tab.isStart && Library.isBookmarked(tab.url)
    val adsAllowedHere = AdBlocker.siteAllow.any { tab.siteHost?.endsWith(it) == true }

    LaunchedEffect(text, editing) {
        if (!editing || text.length < 2 || tab.incognito || !Settings.suggestionsOn() ||
            text.contains("://") || text.startsWith("magnet:", true)
        ) {
            suggestions = emptyList()
        } else {
            delay(250)
            suggestions = Suggest.fetch(text)
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        if (tab.incognito) {
            Text(
                if (tab.isolated) "Incognito" else "Incognito (history only)",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFFB69CFF),
                modifier = Modifier.padding(start = 16.dp, top = 4.dp),
            )
        }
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

        if (editing && suggestions.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                suggestions.take(6).forEach { s ->
                    TextButton(
                        onClick = { host.go(s); editing = false; focus.clearFocus(); suggestions = emptyList() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(s, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Start, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        if (finding) FindBar(tab) { tab.endFind(); onFinding(false) }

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
                        text = { Text("New incognito tab") },
                        onClick = { menu = false; host.newTab(incognito = true) },
                    )
                    DropdownMenuItem(
                        text = { Text("Find in page") },
                        enabled = !tab.isStart,
                        onClick = { menu = false; onFinding(true) },
                    )
                    DropdownMenuItem(
                        text = { Text(if (bookmarked) "Remove bookmark" else "Add bookmark") },
                        enabled = !tab.isStart,
                        onClick = { menu = false; Library.toggleBookmark(tab.title, tab.url) },
                    )
                    DropdownMenuItem(text = { Text("Bookmarks") }, onClick = { menu = false; onBookmarks() })
                    DropdownMenuItem(text = { Text("History") }, onClick = { menu = false; onHistory() })
                    DropdownMenuItem(
                        text = { Text((if (tab.desktop) "✓ " else "") + "Desktop site") },
                        onClick = { menu = false; tab.useDesktopSite(!tab.desktop) },
                    )
                    DropdownMenuItem(
                        text = { Text((if (Settings.adBlock) "✓ " else "") + "Block ads and trackers") },
                        onClick = {
                            menu = false
                            Settings.adBlock = !Settings.adBlock
                            Settings.save()
                            if (!tab.isStart) tab.web.reload()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(if (adsAllowedHere) "✓ Ads allowed on this site" else "Allow ads on this site") },
                        enabled = !tab.isStart && Settings.adBlock,
                        onClick = {
                            menu = false
                            AdBlocker.toggleSite(tab.siteHost)
                            tab.web.reload()
                        },
                    )
                    DropdownMenuItem(text = { Text("Share link") }, onClick = { menu = false; host.shareCurrent() })
                    DropdownMenuItem(text = { Text("Clear browsing data") }, onClick = { menu = false; host.clearData() })
                    DropdownMenuItem(text = { Text("Settings") }, onClick = { menu = false; onSettings() })
                    DropdownMenuItem(text = { Text("About Comet") }, onClick = { menu = false; onAbout() })
                }
            }
        }
    }
}

@Composable
private fun FindBar(tab: BrowserTab, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { requester.requestFocus() }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it; tab.find(it) },
            singleLine = true,
            placeholder = { Text("Find in page") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { tab.findNext(true) }),
            modifier = Modifier.weight(1f).focusRequester(requester),
        )
        Text(
            when {
                query.isEmpty() -> ""
                tab.findCount == 0 -> "0/0"
                else -> "${tab.findIndex + 1}/${tab.findCount}"
            },
            modifier = Modifier.padding(horizontal = 6.dp),
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = { tab.findNext(false) }) { Text("↑", fontSize = 20.sp) }
        TextButton(onClick = { tab.findNext(true) }) { Text("↓", fontSize = 20.sp) }
        TextButton(onClick = onClose) { Text("✕", fontSize = 20.sp) }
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

// ---- tabs --------------------------------------------------------------------------------

@Composable
private fun TabsPage(host: BrowserHost, onDone: () -> Unit) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${host.tabs.size} tabs", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { host.newTab(incognito = true); onDone() }) { Text("Incognito") }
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
                                (if (t.incognito) "Incognito · " else "") + (if (t.isStart) "Start page" else t.url),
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

// ---- bookmarks and history ---------------------------------------------------------------

@Composable
private fun LibraryPage(
    title: String,
    entries: List<Library.Entry>,
    emptyText: String,
    actionLabel: String,
    onAction: (Library.Entry) -> Unit,
    clearAll: (() -> Unit)?,
    onOpen: (String) -> Unit,
    onBack: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            if (clearAll != null && entries.isNotEmpty()) TextButton(onClick = clearAll) { Text("Clear all") }
            TextButton(onClick = onBack) { Text("Back") }
        }
        if (entries.isEmpty()) {
            Text(emptyText, style = MaterialTheme.typography.bodyMedium)
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(entries) { e ->
                    Card(onClick = { onOpen(e.url) }, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    e.url, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            TextButton(onClick = { onAction(e) }) { Text(actionLabel) }
                        }
                    }
                }
            }
        }
    }
}

// ---- settings ----------------------------------------------------------------------------

@Composable
private fun SettingSwitch(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 14.dp, bottom = 2.dp),
    )
}

@Composable
private fun SettingsPage(host: BrowserHost, onBack: () -> Unit) {
    val ads = AdBlocker
    var connections by remember { mutableFloatStateOf(Settings.defaultConnections.toFloat()) }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item {
            Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Settings", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onBack) { Text("Back") }
            }
        }

        item { SectionTitle("Search") }
        items(Settings.engines) { e ->
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = Settings.engineId == e.id,
                    onClick = { Settings.engineId = e.id; Settings.save() },
                )
                Text(e.name)
            }
        }
        if (Settings.engineId == "custom") {
            item {
                OutlinedTextField(
                    value = Settings.customTemplate,
                    onValueChange = { Settings.customTemplate = it; Settings.save() },
                    label = { Text("Search address, with %s for the words") },
                    placeholder = { Text("https://example.com/search?q=%s") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        item {
            SettingSwitch(
                "Search suggestions",
                "Sends what you type to Google. Only used when Google or Comet Search is selected. Never in incognito.",
                Settings.suggestions,
            ) { Settings.suggestions = it; Settings.save() }
        }
        item {
            Text(
                "Quick searches: type yt, w, gh, maps, img, g or ddg, a space, then your words. Example: yt lofi beats.",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        item { SectionTitle("Ad blocker") }
        item {
            SettingSwitch("Block ads and trackers", null, Settings.adBlock) {
                Settings.adBlock = it; Settings.save()
            }
        }
        item {
            SettingSwitch("Hide leftover ad boxes", "Collapses empty banners after their ads are blocked.", Settings.cosmetic) {
                Settings.cosmetic = it; Settings.save()
            }
        }
        item {
            SettingSwitch("Update filter lists automatically", "Every 3 days, about 3 MB.", Settings.autoUpdateLists) {
                Settings.autoUpdateLists = it; Settings.save()
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${ads.ruleCount} rules loaded", style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (ads.lastUpdated == 0L) "Lists not downloaded yet"
                    else "Lists updated " + DateFormat.getDateTimeInstance().format(Date(ads.lastUpdated)),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (ads.status.isNotEmpty()) Text(ads.status, style = MaterialTheme.typography.bodySmall)
                Button(onClick = { ads.update() }, enabled = !ads.updating) {
                    Text(if (ads.updating) "Updating…" else "Update lists now")
                }
                if (ads.siteAllow.isNotEmpty()) {
                    Text("Ads allowed on: " + ads.siteAllow.joinToString(", "), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { ads.siteAllow.toList().forEach { ads.toggleSite(it) } }) {
                        Text("Block ads on all sites again")
                    }
                }
            }
        }

        item { SectionTitle("Browsing") }
        item {
            SettingSwitch("Dark pages", "Darkens websites that have no dark mode of their own.", Settings.darkPages) {
                Settings.darkPages = it; Settings.save(); host.applyDarkToAll()
            }
        }
        item {
            SettingSwitch("Upgrade to https", "Opens http links securely when the site supports it.", Settings.httpsUpgrade) {
                Settings.httpsUpgrade = it; Settings.save()
            }
        }

        item { SectionTitle("Downloads") }
        item {
            SettingSwitch(
                "Auto-tune connections",
                "Starts with a few connections and adds more while speed keeps rising, then stops at the best point.",
                Settings.autoTune,
            ) { Settings.autoTune = it; Settings.save() }
        }
        item {
            Column {
                Text("Most connections per download: ${connections.toInt()}")
                Slider(
                    value = connections,
                    onValueChange = { connections = it },
                    onValueChangeFinished = { Settings.defaultConnections = connections.toInt(); Settings.save() },
                    valueRange = 1f..32f,
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ---- about / credits ---------------------------------------------------------------------

@Composable
private fun AboutPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val version = remember {
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (_: Exception) { "" }
    }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(24.dp),
        ) {
            Image(
                painter = painterResource(R.drawable.comet_logo),
                contentDescription = "Comet",
                modifier = Modifier.padding(24.dp).width(220.dp),
            )
        }
        Spacer(Modifier.height(24.dp))
        Text("Comet", style = MaterialTheme.typography.headlineMedium)
        if (version.isNotEmpty()) Text("Version $version", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(16.dp))
        Text(
            CREDITS,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(32.dp))
        Button(onClick = onBack) { Text("Back to browser") }
    }
}

// ---- downloads ---------------------------------------------------------------------------

@Composable
private fun DownloadsPage(onBack: () -> Unit) {
    val items by DownloadHub.items.collectAsState()
    val maxActive by DownloadHub.maxActive.collectAsState()
    var link by remember { mutableStateOf("") }
    var connections by remember { mutableFloatStateOf(Settings.defaultConnections.toFloat()) }
    var slots by remember(maxActive) { mutableFloatStateOf(maxActive.toFloat()) }

    val pickTorrent = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) DownloadHub.addTorrentFromUri(uri)
    }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Downloads", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = onBack) { Text("Back to browser") }
                }
                OutlinedTextField(
                    value = link,
                    onValueChange = { link = it },
                    label = { Text("Link, magnet or .torrent link") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Connections per download (up to): ${connections.toInt()}")
                Slider(value = connections, onValueChange = { connections = it }, valueRange = 1f..32f)
                Text("Downloads at the same time: ${slots.toInt()}")
                Slider(
                    value = slots,
                    onValueChange = { slots = it },
                    onValueChangeFinished = { DownloadHub.setMaxActive(slots.toInt()) },
                    valueRange = 1f..8f,
                    steps = 6,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { DownloadHub.add(link, connections.toInt()); link = "" },
                        modifier = Modifier.weight(1f),
                    ) { Text("Download") }
                    OutlinedButton(
                        onClick = { pickTorrent.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f),
                    ) { Text("Open .torrent file") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { DownloadHub.pauseAll() }) { Text("Pause all") }
                    TextButton(onClick = { DownloadHub.resumeAll() }) { Text("Resume all") }
                    TextButton(onClick = { DownloadHub.clearFinished() }) { Text("Clear finished") }
                }
            }
        }
        items(items.reversed(), key = { it.id }) { DownloadRow(it) }
    }
}

@Composable
private fun DownloadRow(item: DownloadHub.Item) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            val p = if (item.total > 0) item.done.toFloat() / item.total else 0f
            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
            val peers = if (item.kind == DownloadHub.Kind.TORRENT) " · ${item.peers} peers" else ""
            Text(
                when (item.state) {
                    DownloadHub.State.QUEUED -> "Waiting in queue"
                    DownloadHub.State.PAUSED -> "Paused · ${size(item.done)} of ${size(item.total)}"
                    else -> "${size(item.done)} of ${size(item.total)} · ${size(item.speed)}/s$peers"
                },
                style = MaterialTheme.typography.bodySmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (item.state) {
                    DownloadHub.State.RUNNING, DownloadHub.State.QUEUED ->
                        TextButton(onClick = { DownloadHub.pause(item.id) }) { Text("Pause") }
                    DownloadHub.State.PAUSED, DownloadHub.State.FAILED ->
                        if (item.source.isNotEmpty()) {
                            TextButton(onClick = { DownloadHub.resume(item.id) }) { Text("Resume") }
                        }
                    DownloadHub.State.DONE -> Text("Finished", modifier = Modifier.padding(horizontal = 12.dp))
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { DownloadHub.remove(item.id) }) { Text("Remove") }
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
