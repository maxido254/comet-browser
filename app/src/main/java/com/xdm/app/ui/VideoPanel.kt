package com.xdm.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xdm.app.Notifier
import com.xdm.app.browser.BrowserTab
import com.xdm.app.browser.VideoItem

/**
 * Videos found on the page. It is docked between the page and the bottom bar, not laid over the page:
 * there is no dimmed background and nothing catches touches meant for the page, so you can keep
 * scrolling while it is open. Collapse it to a single slim line, or leave it open.
 */
@Composable
fun VideoDock(tab: BrowserTab, onDownload: (VideoItem) -> Unit) {
    val list = tab.videos
    if (list.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    var open by rememberSaveable(tab.id) { mutableStateOf(false) }
    val added = remember(tab.id) { mutableStateListOf<String>() }

    Column(Modifier.fillMaxWidth().background(cs.surfaceContainer)) {
        HorizontalDivider(color = cs.outlineVariant)
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CometIcon(Ic.DOWNLOAD, cs.primary, 20.dp)
            Text(
                (if (list.size == 1) "1 video found" else "${list.size} videos found"),
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 12.dp),
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
            )
            TextButton(onClick = { tab.rescanVideos() }) { Text("Refresh") }
            TextButton(onClick = { open = !open }) { Text(if (open) "Hide" else "Show") }
        }
        if (open) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
                items(list.toList(), key = { it.url }) { v ->
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                            Text(
                                v.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                            )
                            Text(
                                v.ext.uppercase() + when {
                                    v.hls -> " · streamed video"
                                    v.size > 0 -> " · " + Notifier.formatSize(v.size)
                                    v.size < 0 -> " · checking size…"
                                    else -> ""
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        val done = v.url in added
                        TextButton(onClick = { if (!done) { added.add(v.url); onDownload(v) } }) {
                            Text(if (done) "Added" else "Download")
                        }
                    }
                }
            }
        }
    }
}
