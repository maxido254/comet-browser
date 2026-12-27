package com.xdm.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.webkit.URLUtil
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xdm.app.Vault
import com.xdm.app.browser.BrowserHost
import com.xdm.app.browser.BrowserTab
import com.xdm.app.browser.DownloadRequest

/** Questions the page can ask the person: camera and microphone, location, a long press, a sign-in. */
@Composable
fun BrowserOverlays(host: BrowserHost) {
    host.sitePrompt?.let { p ->
        AlertDialog(
            onDismissRequest = { p.cancel(); host.sitePrompt = null },
            title = { Text("${p.site} wants to ${p.what}") },
            text = { Text("Comet will remember your choice. You can change it any time in Settings, under Site permissions.") },
            confirmButton = { TextButton(onClick = p.allow) { Text("Allow") } },
            dismissButton = { TextButton(onClick = p.block) { Text("Don\u2019t allow") } },
        )
    }
    host.linkMenu?.let { LinkMenuDialog(host, it) }
    host.signIn?.let { SignInDialog(host, it) }
}

private fun copy(ctx: Context, text: String) {
    val cm = ctx.getSystemService(ClipboardManager::class.java)
    cm.setPrimaryClip(ClipData.newPlainText("Comet", text))
    Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
}

private fun share(ctx: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
    try { ctx.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
}

@Composable
private fun Line(text: String, onClick: () -> Unit) {
    Text(
        text,
        fontSize = 16.sp,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 13.dp),
    )
}

@Composable
private fun LinkMenuDialog(host: BrowserHost, m: BrowserHost.LinkMenu) {
    val ctx = LocalContext.current
    fun close() { host.linkMenu = null }
    fun download(url: String) {
        host.onDownload(DownloadRequest(url, m.tab.headersFor(url), URLUtil.guessFileName(url, null, null), null, m.tab.incognito))
        close()
    }
    AlertDialog(
        onDismissRequest = ::close,
        confirmButton = {},
        title = { Text(m.link ?: m.image ?: "", fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                m.link?.let { link ->
                    Line("Open in new tab") { host.newTab(link, m.tab.incognito, background = true); close(); Toast.makeText(ctx, "Opened in a new tab", Toast.LENGTH_SHORT).show() }
                    if (!m.tab.incognito) Line("Open in incognito tab") { host.newTab(link, incognito = true); close() }
                    Line("Copy link address") { copy(ctx, link); close() }
                    Line("Share link") { share(ctx, link); close() }
                    Line("Download link") { download(link) }
                }
                m.image?.let { image ->
                    Line("Open picture in new tab") { host.newTab(image, m.tab.incognito, background = true); close() }
                    Line("Download picture") { download(image) }
                    Line("Copy picture address") { copy(ctx, image); close() }
                }
            }
        },
    )
}

@Composable
private fun SignInDialog(host: BrowserHost, r: BrowserHost.SignInRequest) {
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { r.handler.cancel(); host.signIn = null },
        title = { Text("Sign in to ${r.site}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (r.realm.isNotBlank()) Text(r.realm, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(user, { user = it }, label = { Text("Username") }, singleLine = true)
                OutlinedTextField(
                    pass, { pass = it }, label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { r.handler.proceed(user, pass); host.signIn = null }) { Text("Sign in") } },
        dismissButton = { TextButton(onClick = { r.handler.cancel(); host.signIn = null }) { Text("Cancel") } },
    )
}

/** The "Save password?" bar and the "Fill" chips, shown under the page. */
@Composable
fun VaultBars(tab: BrowserTab) {
    val cs = MaterialTheme.colorScheme
    tab.savePrompt?.let { p ->
        Surface(color = cs.surfaceContainerHigh, tonalElevation = 2.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(if (p.update) "Update this password?" else "Save this password?", fontSize = 16.sp)
                Text(
                    (p.user.ifBlank { "Your sign-in" }) + " \u00b7 " + p.origin.substringAfter("://"),
                    fontSize = 13.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { tab.neverSaveFor() }) { Text("Never for this site") }
                    TextButton(onClick = { tab.savePrompt = null }) { Text("Not now") }
                    Button(onClick = { tab.saveLogin() }) { Text(if (p.update) "Update" else "Save") }
                }
            }
        }
    }
    tab.fillOffer?.let { o ->
        Surface(color = cs.surfaceContainerHigh) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Fill", fontSize = 13.sp, color = cs.onSurfaceVariant)
                o.logins.take(3).forEach { l ->
                    AssistChip(onClick = { tab.fill(l) }, label = { Text(l.user.ifBlank { "Saved password" }, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
                TextButton(onClick = { tab.fillOffer = null }) { Text("Hide") }
            }
        }
    }
}

/** Pick what to clear, like Chrome's "Clear browsing data". */
@Composable
fun ClearDataDialog(onClear: (history: Boolean, cookies: Boolean, cache: Boolean) -> Unit, onDismiss: () -> Unit) {
    var history by remember { mutableStateOf(true) }
    var cookies by remember { mutableStateOf(true) }
    var cache by remember { mutableStateOf(true) }
    @Composable
    fun Option(label: String, note: String, checked: Boolean, set: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().clickable { set(!checked) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = set)
            Column(Modifier.padding(start = 6.dp)) {
                Text(label, fontSize = 16.sp)
                Text(note, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clear browsing data") },
        text = {
            Column {
                Option("Browsing history", "The pages you\u2019ve visited", history) { history = it }
                Option("Cookies and site data", "You\u2019ll be signed out of most sites", cookies) { cookies = it }
                Option("Cached images and files", "Frees up space; pages may load a little slower once", cache) { cache = it }
                Text("Saved passwords and bookmarks stay.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = { onClear(history, cookies, cache); onDismiss() }, enabled = history || cookies || cache) { Text("Clear data") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
