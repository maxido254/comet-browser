package com.xdm.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xdm.app.Library

/** Bookmarks (tab 0) and history (tab 1). */
@Composable
fun LibraryPage(initialTab: Int, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var tab by remember { mutableIntStateOf(initialTab) }
    var folder by remember { mutableStateOf("") }
    var moving by remember { mutableStateOf<Library.Entry?>(null) }
    val folders = Library.bookmarks.map { it.folder }.filter { it.isNotEmpty() }.distinct().sorted()
    if (folder !in folders) folder = ""
    val entries = if (tab == 1) Library.history else Library.bookmarks.filter { folder.isEmpty() || it.folder == folder }
    moving?.let { e -> MoveDialog(e, folders) { moving = null } }

    Column(Modifier.fillMaxSize().background(cs.background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTap(onClick = onBack) { CometIcon(Ic.BACK, cs.onSurface, 24.dp) }
            Text("Library", fontSize = 24.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (tab == 1 && Library.history.isNotEmpty()) {
                TextButton(onClick = { Library.clearHistory() }) { Text("Clear all") }
            }
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("Bookmarks") })
            Spacer(Modifier.size(8.dp))
            FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("History") })
        }
        if (tab == 0 && folders.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                (listOf("") + folders).forEach { f ->
                    FilterChip(selected = folder == f, onClick = { folder = f }, label = { Text(f.ifEmpty { "All" }) })
                    Spacer(Modifier.size(8.dp))
                }
            }
        }
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (tab == 0) "No bookmarks yet. Open a page, then choose Bookmark in the menu."
                    else "Nothing here yet. Pages you visit in normal tabs show up here.",
                    color = cs.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(entries) { e ->
                    val host = e.url.substringAfter("://").substringBefore('/').removePrefix("www.")
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(e.url) }.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).background(tileColor(host)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(host.firstOrNull()?.uppercase() ?: "?", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                            Text(e.title, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(e.url, fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (tab == 0) TextButton(onClick = { moving = e }) { Text("Move") }
                        IconTap(onClick = { if (tab == 0) Library.removeBookmark(e) else Library.removeHistory(e) }) {
                            CometIcon(Ic.CLOSE, cs.onSurfaceVariant, 18.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MoveDialog(e: Library.Entry, folders: List<String>, onClose: () -> Unit) {
    var name by remember { mutableStateOf(e.folder) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Move to folder") },
        text = {
            Column {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Folder name (empty for none)") })
                folders.forEach { f -> TextButton(onClick = { name = f }) { Text(f) } }
            }
        },
        confirmButton = { TextButton(onClick = { Library.moveBookmark(e, name); onClose() }) { Text("Move") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
