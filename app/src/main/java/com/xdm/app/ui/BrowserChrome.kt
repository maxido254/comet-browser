package com.xdm.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.focus.onFocusChanged
import com.xdm.app.R

// ---- address bar --------------------------------------------------------------------------

@Composable
fun AddressBar(
    field: TextFieldValue,
    onField: (TextFieldValue) -> Unit,
    editing: Boolean,
    display: String,
    onFocus: (Boolean) -> Unit,
    onGo: () -> Unit,
    tabCount: Int,
    onTabs: () -> Unit,
    loading: Boolean = false,
    onReload: (() -> Unit)? = null,
    notSecure: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(26.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).height(52.dp)
            .clip(shape).background(cs.surfaceVariant).border(1.dp, cs.outline, shape)
            .padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.comet_emblem),
            contentDescription = "Comet",
            contentScale = ContentScale.Fit,
            modifier = Modifier.width(32.dp).height(20.dp),
        )
        Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            if (!editing && display.isEmpty()) {
                Text(
                    "Search or type web address",
                    color = cs.onSurfaceVariant,
                    fontSize = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (!editing && notSecure && display.isNotEmpty()) {
                Text("Not secure", color = cs.error, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(end = 6.dp))
            }
            BasicTextField(
                value = if (editing) field else TextFieldValue(display),
                onValueChange = onField,
                singleLine = true,
                textStyle = TextStyle(color = cs.onSurface, fontSize = 17.sp),
                cursorBrush = SolidColor(cs.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, keyboardType = KeyboardType.Uri),
                keyboardActions = KeyboardActions(onGo = { onGo() }),
                modifier = Modifier.weight(1f).onFocusChanged { onFocus(it.isFocused) },
            )
            }
        }
        if (onReload != null && !editing) {
            IconTap(onClick = onReload) {
                CometIcon(if (loading) Ic.CLOSE else Ic.RELOAD, cs.onSurfaceVariant, 22.dp)
            }
        }
        TabCountButton(tabCount, onTabs)
    }
}

@Composable
private fun TabCountButton(count: Int, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.height(40.dp).clip(shape).border(1.5.dp, cs.primary, shape)
            .clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CometIcon(Ic.GRID, cs.primary, 18.dp)
        Spacer(Modifier.width(6.dp))
        Text("$count", color = cs.primary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

// ---- suggestions --------------------------------------------------------------------------

enum class SugKind { SEARCH, HISTORY, BOOKMARK }

class Suggestion(val text: String, val url: String, val kind: SugKind)

@Composable
fun SuggestionList(
    items: List<Suggestion>,
    askText: String,
    onAsk: () -> Unit,
    onPick: (Suggestion) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().background(cs.surface).verticalScroll(rememberScrollState())) {
        if (askText.isNotBlank()) {
            SuggestionRow(Ic.SPARKLE, "Ask Comet AI: $askText", null, onAsk)
        }
        items.forEach { s ->
            SuggestionRow(
                when (s.kind) {
                    SugKind.SEARCH -> Ic.SEARCH
                    SugKind.HISTORY -> Ic.CLOCK
                    SugKind.BOOKMARK -> Ic.BOOKMARK
                },
                s.text,
                if (s.kind == SugKind.SEARCH) null else s.url,
            ) { onPick(s) }
        }
    }
}

@Composable
private fun SuggestionRow(ic: Ic, title: String, subtitle: String?, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CometIcon(ic, if (ic == Ic.SPARKLE) cs.primary else cs.onSurfaceVariant, 22.dp, filled = ic == Ic.SPARKLE)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, fontSize = 13.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---- bottom bar ---------------------------------------------------------------------------

enum class NavItem { HOME, TABS, BOOKMARKS, MENU }

@Composable
fun BottomNav(selected: NavItem?, menuBadge: Int, onSelect: (NavItem) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(cs.surface)) {
        HorizontalDivider(color = cs.outlineVariant)
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(64.dp)) {
            NavButton(Ic.HOME, "Home", selected == NavItem.HOME, 0) { onSelect(NavItem.HOME) }
            NavButton(Ic.TABS, "Tabs", selected == NavItem.TABS, 0) { onSelect(NavItem.TABS) }
            NavButton(Ic.BOOKMARK, "Bookmarks", selected == NavItem.BOOKMARKS, 0) { onSelect(NavItem.BOOKMARKS) }
            NavButton(Ic.MENU, "Menu", selected == NavItem.MENU, menuBadge) { onSelect(NavItem.MENU) }
        }
    }
}

@Composable
private fun RowScope.NavButton(ic: Ic, label: String, active: Boolean, badge: Int, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val color = if (active) cs.primary else cs.onSurfaceVariant
    Column(
        Modifier.weight(1f).fillMaxSize().clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box {
            CometIcon(ic, color, 26.dp, filled = active && ic != Ic.MENU)
            if (badge > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd).size(16.dp).clip(CircleShape).background(cs.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("$badge", color = cs.onPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(label, color = color, fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp))
    }
}

// ---- menu ---------------------------------------------------------------------------------

class MenuState(
    val isStart: Boolean,
    val canBack: Boolean,
    val canForward: Boolean,
    val loading: Boolean,
    val bookmarked: Boolean,
    val shortcut: Boolean,
    val desktop: Boolean,
    val adBlock: Boolean,
    val adsAllowedHere: Boolean,
    val blocked: Int,
    val downloads: Int,
    val canReopen: Boolean = false,
)

class MenuActions(
    val back: () -> Unit,
    val forward: () -> Unit,
    val reload: () -> Unit,
    val bookmark: () -> Unit,
    val share: () -> Unit,
    val askAi: () -> Unit,
    val summarize: () -> Unit,
    val newTab: () -> Unit,
    val newIncognito: () -> Unit,
    val downloads: () -> Unit,
    val torrents: () -> Unit,
    val history: () -> Unit,
    val find: () -> Unit,
    val reader: () -> Unit,
    val translate: () -> Unit,
    val translateHere: () -> Unit,
    val shortcut: () -> Unit,
    val desktop: () -> Unit,
    val adBlock: () -> Unit,
    val allowSite: () -> Unit,
    val clearData: () -> Unit,
    val print: () -> Unit,
    val reopen: () -> Unit,
    val homeScreen: () -> Unit,
    val settings: () -> Unit,
    val about: () -> Unit,
)

@Composable
fun MenuSheet(visible: Boolean, s: MenuState, a: MenuActions, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    fun act(f: () -> Unit) {
        onDismiss()
        f()
    }
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { onDismiss() }
            )
        }
        AnimatedVisibility(
            visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = cs.surface,
                tonalElevation = 3.dp,
                shadowElevation = 12.dp,
            ) {
                Column(
                    Modifier.fillMaxWidth().widthIn(max = 640.dp).heightIn(max = 600.dp)
                        .verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 8.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        SheetIcon(Ic.BACK, "Back", s.canBack) { act(a.back) }
                        SheetIcon(Ic.FORWARD, "Forward", s.canForward) { act(a.forward) }
                        SheetIcon(
                            if (s.loading) Ic.CLOSE else Ic.RELOAD,
                            if (s.loading) "Stop" else "Reload",
                            !s.isStart,
                        ) { act(a.reload) }
                        SheetIcon(Ic.BOOKMARK, if (s.bookmarked) "Saved" else "Bookmark", !s.isStart, s.bookmarked) {
                            act(a.bookmark)
                        }
                        SheetIcon(Ic.SHARE, "Share", !s.isStart) { act(a.share) }
                    }
                    HorizontalDivider(color = cs.outlineVariant)
                    MenuRow(Ic.SPARKLE, "Comet AI", null) { act(a.askAi) }
                    MenuRow(Ic.SPARKLE, "Summarize this page", null, enabled = !s.isStart) { act(a.summarize) }
                    HorizontalDivider(color = cs.outlineVariant)
                    MenuRow(Ic.PLUS, "New tab") { act(a.newTab) }
                    MenuRow(Ic.PLUS, "New incognito tab") { act(a.newIncognito) }
                    MenuRow(Ic.TABS, "Reopen closed tab", null, enabled = s.canReopen) { act(a.reopen) }
                    MenuRow(
                        Ic.DOWNLOAD, "Downloads",
                        if (s.downloads > 0) "${s.downloads} in progress" else null,
                    ) { act(a.downloads) }
                    MenuRow(Ic.DOWNLOAD, "Torrents") { act(a.torrents) }
                    MenuRow(Ic.CLOCK, "History") { act(a.history) }
                    MenuRow(Ic.SEARCH, "Find in page", null, enabled = !s.isStart) { act(a.find) }
                    MenuRow(Ic.INFO, "Reader mode", null, enabled = !s.isStart) { act(a.reader) }
                    MenuRow(Ic.SEARCH, "Translate page", null, enabled = !s.isStart) { act(a.translate) }
                    MenuRow(Ic.SEARCH, "Translate here (sends text to Google)", null, enabled = !s.isStart) { act(a.translateHere) }
                    MenuRow(
                        if (s.shortcut) Ic.CLOSE else Ic.PLUS,
                        if (s.shortcut) "Remove from shortcuts" else "Add to shortcuts",
                        null,
                        enabled = !s.isStart,
                    ) { act(a.shortcut) }
                    MenuRow(Ic.PLUS, "Add to phone home screen", null, enabled = !s.isStart) { act(a.homeScreen) }
                    MenuRow(Ic.SHARE, "Print or save as PDF", null, enabled = !s.isStart) { act(a.print) }
                    HorizontalDivider(color = cs.outlineVariant)
                    MenuRow(
                        Ic.GRID, "Desktop site", null,
                        enabled = !s.isStart,
                        trailing = { Switch(checked = s.desktop, onCheckedChange = null) },
                    ) { act(a.desktop) }
                    MenuRow(
                        Ic.INFO, "Block ads and trackers",
                        if (s.isStart) null else "${s.blocked} blocked on this page",
                        trailing = { Switch(checked = s.adBlock, onCheckedChange = null) },
                    ) { act(a.adBlock) }
                    MenuRow(
                        Ic.INFO,
                        if (s.adsAllowedHere) "Ads allowed on this site" else "Allow ads on this site",
                        null,
                        enabled = !s.isStart && s.adBlock,
                        trailing = { Switch(checked = s.adsAllowedHere, onCheckedChange = null, enabled = !s.isStart && s.adBlock) },
                    ) { act(a.allowSite) }
                    HorizontalDivider(color = cs.outlineVariant)
                    MenuRow(Ic.CLOSE, "Clear browsing data") { act(a.clearData) }
                    MenuRow(Ic.GEAR, "Settings") { act(a.settings) }
                    MenuRow(Ic.INFO, "About Comet") { act(a.about) }
                }
            }
        }
    }
}

@Composable
private fun SheetIcon(ic: Ic, label: String, enabled: Boolean, filled: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CometIcon(
            ic,
            if (!enabled) cs.outline else if (filled) cs.primary else cs.onSurface,
            24.dp,
            filled = filled,
        )
        Text(label, fontSize = 11.sp, color = if (enabled) cs.onSurfaceVariant else cs.outline, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun MenuRow(
    ic: Ic,
    title: String,
    subtitle: String? = null,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CometIcon(
            ic,
            if (enabled) (if (ic == Ic.SPARKLE) cs.primary else cs.onSurfaceVariant) else cs.outline,
            22.dp,
            filled = ic == Ic.SPARKLE,
        )
        Column(Modifier.weight(1f).padding(start = 18.dp)) {
            Text(title, fontSize = 16.sp, color = if (enabled) cs.onSurface else cs.outline)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = cs.onSurfaceVariant)
        }
        if (trailing != null) trailing()
    }
}
