package com.xdm.app.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xdm.app.Settings
import com.xdm.app.Vault
import com.xdm.app.browser.SitePerms

/**
 * Returns a function that runs something only after the person proves it's them (phone lock screen).
 * If the phone has no lock, it just runs, since there is nothing to prove it with.
 */
@Composable
private fun rememberUnlock(): (() -> Unit) -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val run = pending
        pending = null
        if (r.resultCode == Activity.RESULT_OK) run?.invoke()
    }
    return { run ->
        val km = ctx.getSystemService(KeyguardManager::class.java)
        val intent = if (km != null && km.isDeviceSecure) {
            km.createConfirmDeviceCredentialIntent("Saved passwords", "Confirm it\u2019s you to see this password")
        } else null
        if (intent == null) run() else { pending = run; launcher.launch(intent) }
    }
}

private fun copySecret(ctx: Context, text: String, secret: Boolean) {
    val cm = ctx.getSystemService(ClipboardManager::class.java)
    val clip = ClipData.newPlainText("Comet", text)
    if (secret && Build.VERSION.SDK_INT >= 33) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    cm.setPrimaryClip(clip)
    Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
}

@Composable
fun PasswordsPage(onBack: () -> Unit, onOpenSite: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<Vault.Login?>(null) }
    var adding by remember { mutableStateOf(false) }
    val shown = Vault.logins.filter {
        query.isBlank() || it.origin.contains(query, true) || it.user.contains(query, true)
    }.sortedBy { it.origin }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item { PageTitle("Passwords", onBack) }
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Offer to save passwords")
                    Text("Comet asks after you sign in. Passwords are locked on this phone.", fontSize = 12.sp, color = cs.onSurfaceVariant)
                }
                Switch(checked = Settings.savePasswords, onCheckedChange = { Settings.savePasswords = it; Settings.save() })
            }
        }
        item {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text("Search passwords") },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
        }
        item {
            OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text("Add a password") }
        }
        item { ExportPasswords() }
        if (shown.isEmpty()) {
            item {
                Text(
                    if (Vault.logins.isEmpty()) "Nothing saved yet. When you sign in to a site, Comet will offer to remember it."
                    else "No matches.",
                    color = cs.onSurfaceVariant, modifier = Modifier.padding(vertical = 20.dp),
                )
            }
        }
        items(shown, key = { it.id }) { l ->
            Column(Modifier.fillMaxWidth().clickable { open = l }.padding(vertical = 12.dp)) {
                Text(l.origin.substringAfter("://"), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(l.user.ifBlank { "No username" }, fontSize = 13.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            HorizontalDivider(color = cs.outlineVariant)
        }
        if (Vault.neverFor.isNotEmpty()) {
            item { Text("Never saved for", style = MaterialTheme.typography.titleMedium, color = cs.primary, modifier = Modifier.padding(top = 22.dp, bottom = 4.dp)) }
            items(Vault.neverFor.toList(), key = { "never-$it" }) { site ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(site.substringAfter("://"), modifier = Modifier.weight(1f))
                    TextButton(onClick = { Vault.allowAgain(site) }) { Text("Ask again") }
                }
            }
        }
    }

    open?.let { l -> LoginDialog(l, onClose = { open = null }, onOpenSite = { onOpenSite(l.origin); open = null }) }
    if (adding) AddLoginDialog(onClose = { adding = false })
}

@Composable
private fun LoginDialog(l: Vault.Login, onClose: () -> Unit, onOpenSite: () -> Unit) {
    val ctx = LocalContext.current
    val unlock = rememberUnlock()
    var revealed by remember(l.id) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(l.origin.substringAfter("://"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Username", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(l.user.ifBlank { "None" }, modifier = Modifier.weight(1f))
                    if (l.user.isNotBlank()) TextButton(onClick = { copySecret(ctx, l.user, false) }) { Text("Copy") }
                }
                Text("Password", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(revealed ?: "\u2022\u2022\u2022\u2022\u2022\u2022\u2022\u2022", modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        if (revealed != null) revealed = null
                        else unlock { revealed = Vault.password(l) ?: "Can\u2019t read this password" }
                    }) { Text(if (revealed != null) "Hide" else "Show") }
                    TextButton(onClick = { unlock { Vault.password(l)?.let { copySecret(ctx, it, true) } } }) { Text("Copy") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onOpenSite) { Text("Open site") } },
        dismissButton = {
            Row {
                TextButton(onClick = { Vault.remove(l.id); onClose() }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onClose) { Text("Close") }
            }
        },
    )
}

@Composable
private fun AddLoginDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var site by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Add a password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(site, { site = it }, label = { Text("Website, like example.com") }, singleLine = true)
                OutlinedTextField(user, { user = it }, label = { Text("Username or email") }, singleLine = true)
                OutlinedTextField(
                    pass, { pass = it }, label = { Text("Password") }, singleLine = true,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = { TextButton(onClick = { show = !show }) { Text(if (show) "Hide" else "Show") } },
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val origin = Vault.originOf("https://" + site.trim().removePrefix("https://").removePrefix("http://").trimEnd('/'))
                if (origin == null || pass.isEmpty()) {
                    Toast.makeText(ctx, "Add a website and a password.", Toast.LENGTH_SHORT).show()
                } else {
                    Vault.save(origin, user.trim(), pass)
                    onClose()
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
fun SitePermissionsPage(onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val entries = SitePerms.all()
    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item { PageTitle("Site permissions", onBack) }
        item {
            Text(
                "Sites ask before using your camera, microphone or location. Your answers are kept here.",
                color = cs.onSurfaceVariant, modifier = Modifier.padding(bottom = 10.dp),
            )
        }
        if (entries.isEmpty()) {
            item { Text("No sites have asked yet.", modifier = Modifier.padding(vertical = 16.dp)) }
        } else {
            item { OutlinedButton(onClick = { SitePerms.clear() }, modifier = Modifier.fillMaxWidth()) { Text("Reset all") } }
        }
        items(entries, key = { it.origin + it.kind.name }) { e ->
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(e.origin.substringAfter("://"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        e.kind.noun.replaceFirstChar { it.uppercase() } + ": " + (if (e.allowed) "allowed" else "not allowed"),
                        fontSize = 13.sp, color = cs.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { SitePerms.forget(e.origin, e.kind) }) { Text("Reset") }
            }
            HorizontalDivider(color = cs.outlineVariant)
        }
    }
}

@Composable
private fun PageTitle(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTap(onClick = onBack) { CometIcon(Ic.BACK, MaterialTheme.colorScheme.onSurface, 24.dp) }
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 4.dp))
    }
}

/** Saves every password to a CSV file the person picks, after the phone's lock check. */
@Composable
private fun ExportPasswords() {
    val ctx = LocalContext.current
    val unlock = rememberUnlock()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        fun cell(v: String) = "\"" + v.replace("\"", "\"\"") + "\""
        val csv = StringBuilder("name,url,username,password\r\n")
        var skipped = 0
        for (l in Vault.logins) {
            val p = Vault.password(l)
            if (p == null) { skipped++; continue }
            csv.append(listOf(l.origin.substringAfter("://"), l.origin, l.user, p).joinToString(",") { cell(it) }).append("\r\n")
        }
        val ok = try {
            ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(csv.toString().toByteArray()) } != null
        } catch (e: Exception) { false }
        val message = if (!ok) "Couldn\u2019t save the file" else if (skipped > 0) "Saved, but $skipped couldn\u2019t be read" else "Passwords saved. Delete the file when you\u2019re done."
        Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()
    }
    OutlinedButton(
        onClick = { unlock { save.launch("Comet Passwords.csv") } },
        enabled = Vault.logins.isNotEmpty(),
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Export passwords") }
}
