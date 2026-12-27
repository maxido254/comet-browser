package com.xdm.app

import android.Manifest
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.xdm.app.ai.AiChat
import com.xdm.app.browser.Suggest
import com.xdm.app.ui.*
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.ViewGroup
import android.view.WindowManager
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import com.xdm.app.browser.DownloadRequest
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

private const val CREDITS = "Created by Maxido Studios and Inc 2026"
private const val SPLASH_CREDIT = "Created and designed by Maxx and Knight"
private const val SUPPORT_EMAIL = "maxkyle921@gmail.com"
private const val SUPPORT_WHATSAPP = "+254 115710055"

class MainActivity : ComponentActivity() {
    private lateinit var host: BrowserHost
    private var tvCursor: com.xdm.app.tv.TvCursor? = null

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        (tvCursor?.onKey(event) == true) || super.dispatchKeyEvent(event)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val ask = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT < 29) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (ask.isNotEmpty()) requestPermissions(ask.toTypedArray(), 1)
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir, "Comet")
        Settings.init(this)
        com.xdm.app.ai.LocalAi.init(this)
        com.xdm.app.ai.ChatStore.init(this)
        if (intent?.action == Launch.OPEN_AI) Launch.openAi = true
        AdBlocker.init(this)
        Library.init(this)
        Vault.init(this)
        com.xdm.app.browser.SitePerms.init(this)
        DownloadHub.init(this, dir)
        DownloadHub.resumeInterrupted()
        host = BrowserHost(this)
        tvCursor = com.xdm.app.tv.TvCursor(this) { host.tabs.getOrNull(host.currentIndex)?.web }
        if (savedInstanceState == null) host.handleIntent(intent)
        setContent {
            CometTheme(incognito = host.current.incognito) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    var splash by rememberSaveable { mutableStateOf(true) }
                    if (splash) Splash { splash = false } else App(host) { finish() }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Launch.OPEN_AI) { Launch.openAi = true; return }
        host.handleIntent(intent)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Low on memory: tabs in the background let go of their pages before Android has to close the app.
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) host.trim(aggressive = true)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (host.customView != null && packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            try { enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().build()) } catch (_: Exception) { }
        }
    }

    override fun onStop() {
        host.saveSession()
        // Write cookies to disk now, so staying signed in survives the app being closed from Recents.
        try { android.webkit.CookieManager.getInstance().flush() } catch (_: Exception) { }
        super.onStop()
    }

    override fun onDestroy() {
        host.destroyAll()
        super.onDestroy()
    }
}

private enum class Page { BROWSER, TABS, DOWNLOADS, TORRENTS, LIBRARY, AI, SETTINGS, ABOUT, PASSWORDS, SITES }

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
    Box(Modifier.fillMaxSize().background(Color(0xFF070A11)).systemBarsPadding()) {
        Column(
            Modifier.align(Alignment.Center).alpha(alpha),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(R.drawable.comet_emblem),
                contentDescription = "Comet",
                contentScale = ContentScale.Fit,
                modifier = Modifier.width(190.dp),
            )
            Spacer(Modifier.height(14.dp))
            Text("Comet", color = Color(0xFFE7EBF3), fontSize = 34.sp, fontWeight = FontWeight.Medium, letterSpacing = 2.sp)
        }
        Text(
            SPLASH_CREDIT,
            color = Color(0xFF6F7B94),
            fontSize = 12.sp,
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
    var libraryTab by remember { mutableIntStateOf(0) }
    var autoPick by remember { mutableStateOf(false) }
    val tab = host.current
    val activity = LocalContext.current as ComponentActivity
    LaunchedEffect(Launch.openAi) {
        if (Launch.openAi) { Launch.openAi = false; page = Page.AI }
    }
    if (Background.askNow) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { Background.markAsked(activity) },
            title = { Text("Keep downloads running") },
            text = {
                Text(
"Allow Comet to keep downloading while you use other apps."
                )
            },
            confirmButton = {
                TextButton(onClick = { Background.markAsked(activity); Background.openExemption(activity) }) { Text("Allow") }
            },
            dismissButton = { TextButton(onClick = { Background.markAsked(activity) }) { Text("Not now") } },
        )
    }

    // Incognito tabs hide themselves from screenshots and the recent-apps view.
    SideEffect {
        if (tab.incognito) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    LaunchedEffect(tab) { finding = false }

    fun openAi(pick: Boolean = false) {
        autoPick = pick
        page = Page.AI
    }

    fun ask(text: String) {
        if (Settings.aiReady() && text.isNotBlank()) AiChat.send(text, null) else AiChat.draft = text
        openAi()
    }

    fun summarize() {
        tab.readPage { text ->
            AiChat.newChat()
            AiChat.attachPage(tab.title, tab.url, text)
            if (Settings.aiReady()) AiChat.send("Summarize this page in a few short points.", null)
            openAi()
        }
    }

    BackHandler {
        when {
            host.customView != null -> host.hideCustomView()
            finding -> { tab.endFind(); finding = false }
            page == Page.PASSWORDS || page == Page.SITES -> page = Page.SETTINGS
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
                onTorrents = { page = Page.TORRENTS },
                onLibrary = { t -> libraryTab = t; page = Page.LIBRARY },
                onSettings = { page = Page.SETTINGS },
                onAbout = { page = Page.ABOUT },
                onAi = { pick -> openAi(pick) },
                onAsk = { ask(it) },
                onSummarize = { summarize() },
            )
            Page.TABS -> TabsPage(host) { page = Page.BROWSER }
            Page.DOWNLOADS -> DownloadsPage(torrents = false) { page = Page.BROWSER }
            Page.TORRENTS -> DownloadsPage(torrents = true) { page = Page.BROWSER }
            Page.LIBRARY -> LibraryPage(
                initialTab = libraryTab,
                onOpen = { host.go(it); page = Page.BROWSER },
                onBack = { page = Page.BROWSER },
            )
            Page.AI -> AiPage(
                autoPick = autoPick,
                onPickConsumed = { autoPick = false },
                onBack = { page = Page.BROWSER },
            )
            Page.SETTINGS -> SettingsPage(host, { page = Page.BROWSER }, { page = Page.PASSWORDS }, { page = Page.SITES })
            Page.PASSWORDS -> PasswordsPage({ page = Page.SETTINGS }) { site -> host.go(site); page = Page.BROWSER }
            Page.SITES -> SitePermissionsPage { page = Page.SETTINGS }
            Page.ABOUT -> AboutPage { page = Page.BROWSER }
        }
        host.customView?.let { v ->
            AndroidView(factory = { v }, modifier = Modifier.fillMaxSize())
        }
    }
}

// ---- browser -----------------------------------------------------------------------------

private fun localSuggestions(q: String, incognito: Boolean): List<Suggestion> {
    val ql = q.lowercase()
    fun hit(e: Library.Entry) = e.title.lowercase().contains(ql) || e.url.lowercase().contains(ql)
    val b = Library.bookmarks.filter { hit(it) }.take(2).map { Suggestion(it.title, it.url, SugKind.BOOKMARK) }
    val h = if (incognito) emptyList()
    else Library.history.filter { hit(it) }.take(3).map { Suggestion(it.title, it.url, SugKind.HISTORY) }
    return (b + h).distinctBy { it.url }.take(4)
}

@Composable
private fun BrowserPage(
    host: BrowserHost,
    tab: BrowserTab,
    finding: Boolean,
    onFinding: (Boolean) -> Unit,
    onTabs: () -> Unit,
    onDownloads: () -> Unit,
    onTorrents: () -> Unit,
    onLibrary: (Int) -> Unit,
    onSettings: () -> Unit,
    onAbout: () -> Unit,
    onAi: (Boolean) -> Unit,
    onAsk: (String) -> Unit,
    onSummarize: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var field by remember { mutableStateOf(TextFieldValue("")) }
    var editing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf(emptyList<Suggestion>()) }
    var clearing by remember { mutableStateOf(false) }
    val pageCtx = LocalContext.current
    val downloads by DownloadHub.items.collectAsState()
    val active = downloads.count { it.state == DownloadHub.State.RUNNING || it.state == DownloadHub.State.QUEUED }
    val bookmarked = !tab.isStart && Library.isBookmarked(tab.url)
    val isShortcut = !tab.isStart && Library.isShortcut(tab.url)
    val adsAllowedHere = AdBlocker.siteAllow.any { tab.siteHost?.endsWith(it) == true }
    val display = if (tab.isStart) "" else (tab.siteHost?.removePrefix("www.") ?: tab.url)
    val imeUp = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val showSuggestions = editing && field.text.isNotBlank() && !field.text.contains("://")

    LaunchedEffect(field.text, editing) {
        val q = field.text.trim()
        if (!editing || q.isEmpty() || q.contains("://")) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        val local = localSuggestions(q, tab.incognito)
        suggestions = local
        if (q.length >= 2 && !tab.incognito && Settings.suggestionsOn() && !q.startsWith("magnet:", true)) {
            delay(250)
            val remote = Suggest.fetch(q).map { Suggestion(it, it, SugKind.SEARCH) }
            suggestions = local + remote.filter { r -> local.none { it.text.equals(r.text, true) } }
        }
    }

    fun shortcutTitle(): String =
        (tab.siteHost?.removePrefix("www.")?.substringBefore('.') ?: tab.title)
            .replaceFirstChar { it.uppercase() }

    val actions = MenuActions(
        back = { tab.web.goBack() },
        forward = { tab.web.goForward() },
        reload = { tab.reloadOrStop() },
        bookmark = { Library.toggleBookmark(tab.title, tab.url) },
        share = { host.shareCurrent() },
        askAi = { onAi(false) },
        summarize = onSummarize,
        newTab = { host.newTab() },
        newIncognito = { host.newTab(incognito = true) },
        downloads = onDownloads,
        torrents = onTorrents,
        history = { onLibrary(1) },
        find = { onFinding(true) },
        reader = { tab.readerMode() },
        translate = { tab.translate() },
        translateHere = { tab.translateHere() },
        shortcut = { Library.toggleShortcut(shortcutTitle(), tab.url) },
        desktop = { tab.useDesktopSite(!tab.desktop) },
        adBlock = {
            Settings.adBlock = !Settings.adBlock
            Settings.save()
            if (!tab.isStart) tab.web.reload()
        },
        allowSite = {
            AdBlocker.toggleSite(tab.siteHost)
            tab.web.reload()
        },
        clearData = { clearing = true },
        print = { tab.print() },
        reopen = { host.reopenClosed() },
        homeScreen = { pinToHomeScreen(pageCtx, tab.title.ifBlank { display }, tab.url) },
        settings = onSettings,
        about = onAbout,
    )

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(cs.background).statusBarsPadding().imePadding()) {
            AddressBar(
                field = field,
                onField = { if (editing) field = it },
                editing = editing,
                display = display,
                onFocus = { focused ->
                    if (focused && !editing) {
                        val full = if (tab.isStart) "" else tab.url
                        field = TextFieldValue(full, TextRange(0, full.length))
                        editing = true
                    } else if (!focused) {
                        editing = false
                    }
                },
                onGo = {
                    host.go(field.text)
                    editing = false
                    focus.clearFocus()
                },
                tabCount = host.tabs.size,
                onTabs = onTabs,
                loading = tab.progress < 100,
                onReload = if (tab.isStart) null else ({ tab.reloadOrStop() }),
                notSecure = tab.url.startsWith("http://", true),
            )
            if (tab.progress < 100) {
                LinearProgressIndicator(
                    progress = { tab.progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                )
            } else {
                Spacer(Modifier.height(2.dp))
            }

            if (finding) FindBar(tab) { tab.endFind(); onFinding(false) }

            Box(Modifier.weight(1f)) {
                WebHost(tab)
                if (tab.isStart) {
                    HomePage(
                        incognito = tab.incognito,
                        isolated = tab.isolated,
                        onSearch = { host.go(it) },
                        onAsk = onAsk,
                        onAskPhoto = { onAi(true) },
                        onOpen = { host.go(it) },
                    )
                }
                if (showSuggestions) {
                    SuggestionList(
                        items = suggestions,
                        askText = field.text.trim(),
                        onAsk = {
                            val q = field.text.trim()
                            editing = false
                            focus.clearFocus()
                            onAsk(q)
                        },
                        onPick = { s ->
                            host.go(s.url)
                            editing = false
                            focus.clearFocus()
                            suggestions = emptyList()
                        },
                    )
                }
            }

            VaultBars(tab)

            if (!imeUp) {
                VideoDock(tab) { v ->
                    host.onDownload(
                        DownloadRequest(v.url, tab.headersFor(v.url), if (v.hls) v.label + ".mp4" else v.label, null, tab.incognito)
                    )
                }
            }

            if (!imeUp) {
                BottomNav(
                    selected = if (tab.isStart) NavItem.HOME else null,
                    menuBadge = active,
                    onSelect = { item ->
                        when (item) {
                            NavItem.HOME -> {
                                focus.clearFocus()
                                if (!tab.isStart) tab.showStart()
                            }
                            NavItem.TABS -> onTabs()
                            NavItem.BOOKMARKS -> onLibrary(0)
                            NavItem.MENU -> menu = true
                        }
                    },
                )
            }
        }

        MenuSheet(
            visible = menu,
            s = MenuState(
                isStart = tab.isStart,
                canBack = tab.canGoBack,
                canForward = tab.canGoForward,
                loading = tab.progress < 100,
                bookmarked = bookmarked,
                shortcut = isShortcut,
                desktop = tab.desktop,
                adBlock = Settings.adBlock,
                adsAllowedHere = adsAllowedHere,
                blocked = tab.blocked,
                downloads = active,
                canReopen = host.closedCount > 0,
            ),
            a = actions,
            onDismiss = { menu = false },
        )
        BrowserOverlays(host)
        if (clearing) {
            ClearDataDialog(
                onClear = { h, c, k -> host.clearData(h, c, k) },
                onDismiss = { clearing = false },
            )
        }
    }
}

/** Puts a shortcut to the page on the phone's own home screen. */
private fun pinToHomeScreen(ctx: android.content.Context, title: String, url: String) {
    try {
        if (!url.startsWith("http") ||
            !androidx.core.content.pm.ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)
        ) {
            android.widget.Toast.makeText(ctx, "Your launcher can\u2019t add this shortcut.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(url), ctx, MainActivity::class.java)
        val info = androidx.core.content.pm.ShortcutInfoCompat.Builder(ctx, "site-" + url.hashCode())
            .setShortLabel(title.take(24).ifBlank { "Comet" })
            .setIntent(open)
            .setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(ctx, R.mipmap.ic_launcher))
            .build()
        androidx.core.content.pm.ShortcutManagerCompat.requestPinShortcut(ctx, info, null)
    } catch (_: Exception) {
        android.widget.Toast.makeText(ctx, "Couldn\u2019t add the shortcut.", android.widget.Toast.LENGTH_SHORT).show()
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
        factory = { c ->
            SwipeRefreshLayout(c).apply {
                val frame = FrameLayout(c)
                addView(frame)
                tag = frame
            }
        },
        update = { pull ->
            val container = pull.tag as FrameLayout
            // Only pull when the page is already at its top.
            pull.setOnChildScrollUpCallback { _, _ -> !tab.hasWeb || tab.isStart || tab.web.scrollY > 0 || tab.touchInPanel }
            pull.setOnRefreshListener {
                tab.web.reload()
                pull.postDelayed({ pull.isRefreshing = false }, 800)
            }
            if (tab.isStart && !tab.hasWeb) {
                // A home-screen tab has no page yet, so there is nothing to attach.
                container.removeAllViews()
            } else if (container.getChildAt(0) !== tab.web) {
                container.removeAllViews()
                (tab.web.parent as? ViewGroup)?.removeView(tab.web)
                container.addView(
                    tab.web,
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
            }
        },
        onRelease = { (it.tag as FrameLayout).removeAllViews() },
        modifier = Modifier.fillMaxSize(),
    )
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
private fun SettingsPage(host: BrowserHost, onBack: () -> Unit, onPasswords: () -> Unit, onSites: () -> Unit) {
    val ads = AdBlocker
    var connections by remember { mutableFloatStateOf(Settings.defaultConnections.toFloat()) }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item {
            BackBar("Settings", onBack)
        }

        item { SectionTitle("Search") }
        item {
            Text(
                "Comet searches with Google.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            SettingSwitch(
                "Search suggestions",
                "Show ideas as you type in the address bar",
                Settings.suggestions,
            ) { Settings.suggestions = it; Settings.save() }
        }

        item { SectionTitle("Passwords and privacy") }
        item {
            SettingSwitch(
                "Offer to save passwords",
                "Comet asks after you sign in, and keeps them locked on this phone",
                Settings.savePasswords,
            ) { Settings.savePasswords = it; Settings.save() }
        }
        item {
            OutlinedButton(onClick = onPasswords, modifier = Modifier.fillMaxWidth()) {
                Text("Saved passwords (${Vault.logins.size})")
            }
        }
        item {
            OutlinedButton(onClick = onSites, modifier = Modifier.fillMaxWidth()) { Text("Site permissions") }
        }

        item { SectionTitle("Ad blocker") }
        item {
            SettingSwitch("Block ads and trackers", "Pages load faster and use less data", Settings.adBlock) {
                Settings.adBlock = it; Settings.save()
            }
        }
        item {
            SettingSwitch("Hide leftover ad boxes", "Tidies up the empty gaps ads leave behind", Settings.cosmetic) {
                Settings.cosmetic = it; Settings.save()
            }
        }
        item {
            SettingSwitch("Keep the blocker up to date", "Refreshes its lists every few days", Settings.autoUpdateLists) {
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

        item { SectionTitle("Comet AI") }
        item { AiSetup() }

        item { SectionTitle("Home screen") }
        item {
            SettingSwitch("Top stories", "Show the news on your home screen", Settings.newsOn) {
                Settings.newsOn = it; Settings.save()
            }
        }

        item { SectionTitle("Browsing") }
        item {
            val ctxB = LocalContext.current
            val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
            OutlinedButton(
                onClick = {
                    try {
                        val rm = if (Build.VERSION.SDK_INT >= 29) ctxB.getSystemService(android.app.role.RoleManager::class.java) else null
                        if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_BROWSER) &&
                            !rm.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER)
                        ) {
                            roleLauncher.launch(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER))
                        } else {
                            ctxB.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                        }
                    } catch (_: Exception) {
                        android.widget.Toast.makeText(ctxB, "Open Android settings and look for Default apps.", android.widget.Toast.LENGTH_LONG).show()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Make Comet my default browser") }
        }
        item {
            var zoom by remember { mutableFloatStateOf(Settings.textZoom.toFloat()) }
            Column {
                Text("Text size: ${zoom.toInt()}%")
                Slider(
                    value = zoom,
                    onValueChange = { zoom = it },
                    onValueChangeFinished = {
                        Settings.textZoom = (Math.round(zoom / 10f) * 10).coerceIn(50, 200)
                        Settings.save()
                        host.applyTextSizeToAll()
                    },
                    valueRange = 50f..200f,
                )
            }
        }
        item {
            SettingSwitch("Dark pages", "Turns websites dark when they can be", Settings.darkPages) {
                Settings.darkPages = it; Settings.save(); host.applyDarkToAll()
            }
        }
        item {
            SettingSwitch("Use secure sites when possible", "Switches to the https version whenever a site has one", Settings.httpsUpgrade) {
                Settings.httpsUpgrade = it; Settings.save()
            }
        }

        item {
            SettingSwitch("Clean tracking out of links", "Removes the extra bits sites add to follow you", Settings.stripTracking) {
                Settings.stripTracking = it; Settings.save()
            }
        }
        item {
            SettingSwitch("Ask sites not to track me", "Sends a \u201cplease don\u2019t track or sell my data\u201d signal", Settings.gpc) {
                Settings.gpc = it; Settings.save()
            }
        }
        item {
            SettingSwitch("Start fresh every time", "Clears cookies, site data and history when you close Comet", Settings.clearOnExit) {
                Settings.clearOnExit = it; Settings.save()
            }
        }
        item {
            SettingSwitch("Block third-party cookies", "Stops ads and widgets on other sites from following you", Settings.blockThirdParty) {
                Settings.blockThirdParty = it; Settings.save(); host.applyPrivacyToAll()
            }
        }
        item { SectionTitle("Live wallpaper") }
        item {
            val ctxW = LocalContext.current
            val pickWp = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
                if (uri != null) {
                    try { ctxW.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
                    Settings.wallpaperUri = uri.toString(); Settings.wallpaper = "file"; Settings.save()
                }
            }
            Column(Modifier.padding(vertical = 4.dp)) {
                Text("Moves behind the home page. Pick a video, GIF or picture of your own.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((id, label) in listOf("none" to "Off", "stars" to "Stars", "aurora" to "Aurora", "nebula" to "Nebula")) {
                        FilterChip(selected = Settings.wallpaper == id, onClick = { Settings.wallpaper = id; Settings.save() }, label = { Text(label) })
                    }
                    FilterChip(selected = Settings.wallpaper == "file", onClick = { pickWp.launch(arrayOf("video/*", "image/*")) }, label = { Text("Custom (pick a file)") })
                }
            }
        }
        item { SectionTitle("Colour") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                for ((name, c) in com.xdm.app.ui.accentChoices) {
                    Box(
                        Modifier.size(34.dp)
                            .background(c, androidx.compose.foundation.shape.CircleShape)
                            .border(
                                2.dp,
                                if (Settings.accent == name) Color.White else Color.Transparent,
                                androidx.compose.foundation.shape.CircleShape,
                            )
                            .clickable { Settings.accent = name; Settings.save() },
                    )
                }
            }
        }

        item { SectionTitle("Downloads") }
        item {
            SettingSwitch(
                "Pick the best speed for me",
                "Comet chooses how many connections each download uses",
                Settings.autoTune,
            ) { Settings.autoTune = it; Settings.save() }
        }
        item {
            val maxActive by DownloadHub.maxActive.collectAsState()
            var slots by remember(maxActive) { mutableFloatStateOf(maxActive.toFloat()) }
            Column {
                Text("Downloads at the same time: ${slots.toInt()}")
                Slider(
                    value = slots,
                    onValueChange = { slots = it },
                    onValueChangeFinished = { DownloadHub.setMaxActive(slots.toInt()) },
                    valueRange = 1f..8f,
                    steps = 6,
                )
            }
        }
        item {
            val bgCtx = LocalContext.current
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Keep downloading when I use other apps", modifier = Modifier.weight(1f))
                TextButton(onClick = { Background.openExemption(bgCtx) }) { Text("Allow") }
            }
        }
        item {
            Column {
                Text("Connections per download: ${connections.toInt()} (more is faster, up to a point)")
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
    fun open(uri: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Box(Modifier.padding(horizontal = 16.dp)) { BackBar("About", onBack) }
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.comet_emblem),
                contentDescription = "Comet",
                modifier = Modifier.width(170.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text("Comet", style = MaterialTheme.typography.headlineMedium)
            if (version.isNotEmpty()) {
                Text("Version $version", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(28.dp))
            Text(CREDITS, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            TextButton(onClick = { open("mailto:$SUPPORT_EMAIL") }) { Text(SUPPORT_EMAIL) }
            TextButton(onClick = { open("https://wa.me/254115710055") }) { Text("WhatsApp support  $SUPPORT_WHATSAPP") }
        }
    }
}

/** A title with a back arrow, used at the top of full-screen pages. */
@Composable
private fun BackBar(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTap(onClick = onBack) { CometIcon(Ic.BACK, MaterialTheme.colorScheme.onSurface, 24.dp) }
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 4.dp))
    }
}

// ---- downloads ---------------------------------------------------------------------------

@Composable
private fun DownloadsPage(torrents: Boolean, onBack: () -> Unit) {
    val all by DownloadHub.items.collectAsState()
    val items = all.filter { (it.kind == DownloadHub.Kind.TORRENT) == torrents }
    var link by remember { mutableStateOf("") }
    val pickTorrent = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) DownloadHub.addTorrentFromUri(uri)
    }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BackBar(if (torrents) "Torrents" else "Downloads", onBack)
                OutlinedTextField(
                    value = link,
                    onValueChange = { link = it },
                    label = { Text(if (torrents) "Paste a magnet link" else "Paste a link to download") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { DownloadHub.add(link, Settings.defaultConnections); link = "" },
                        enabled = link.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) { Text("Download") }
                    if (torrents) {
                        OutlinedButton(
                            onClick = { pickTorrent.launch(arrayOf("*/*")) },
                            modifier = Modifier.weight(1f),
                        ) { Text("Open file") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { DownloadHub.pauseAll() }) { Text("Pause all") }
                    TextButton(onClick = { DownloadHub.resumeAll() }) { Text("Resume all") }
                    TextButton(onClick = { DownloadHub.clearFinished() }) { Text("Clear") }
                }
            }
        }
        items(items.reversed(), key = { it.id }) { DownloadRow(it) }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun DownloadRow(item: DownloadHub.Item) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val ext = com.xdm.app.engine.FileTypes.extOf(item.name)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            val p = if (item.total > 0) item.done.toFloat() / item.total else 0f
            if (item.state != DownloadHub.State.DONE) {
                if (item.state == DownloadHub.State.SAVING) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
            }
            val peers = if (item.kind == DownloadHub.Kind.TORRENT) " \u00b7 ${item.peers} peers" else ""
            val left = if (item.etaSec >= 0) " \u00b7 " + Notifier.formatEta(item.etaSec) else ""
            Text(
                when (item.state) {
                    DownloadHub.State.QUEUED -> "Waiting for its turn"
                    DownloadHub.State.PAUSED -> "Paused \u00b7 ${size(item.done)} of ${size(item.total)}"
                    DownloadHub.State.SAVING -> "Saving\u2026"
                    DownloadHub.State.DONE -> size(item.total)
                    DownloadHub.State.FAILED -> "Couldn\u2019t finish"
                    else -> "${size(item.done)} of ${size(item.total)} \u00b7 ${size(item.speed)}/s$left$peers"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (item.state) {
                    DownloadHub.State.RUNNING, DownloadHub.State.QUEUED ->
                        TextButton(onClick = { DownloadHub.pause(item.id) }) { Text("Pause") }
                    DownloadHub.State.PAUSED, DownloadHub.State.FAILED ->
                        if (item.source.isNotEmpty()) {
                            TextButton(onClick = { DownloadHub.resume(item.id) }) { Text("Resume") }
                        }
                    DownloadHub.State.SAVING -> Unit
                    DownloadHub.State.DONE -> {
                        if (item.savedUri != null) {
                            TextButton(onClick = {
                                try {
                                    val mime = com.xdm.app.engine.FileTypes.mimeFromExt(ext) ?: "*/*"
                                    ctx.startActivity(
                                        android.content.Intent(android.content.Intent.ACTION_VIEW)
                                            .setDataAndType(android.net.Uri.parse(item.savedUri), mime)
                                            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    )
                                } catch (_: Exception) {
                                    android.widget.Toast.makeText(ctx, "There\u2019s no app on this phone that can open this file", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }) { Text("Open") }
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    // Delete takes the saved file off the phone too, not just the list entry.
                    item.savedUri?.let { u -> try { ctx.contentResolver.delete(android.net.Uri.parse(u), null, null) } catch (_: Exception) { } }
                    DownloadHub.remove(item.id)
                }) { Text("Delete") }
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
