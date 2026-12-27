package com.xdm.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xdm.app.R
import com.xdm.app.browser.BrowserHost
import com.xdm.app.browser.BrowserTab

@Composable
fun TabsPage(host: BrowserHost, onDone: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().background(cs.background).statusBarsPadding().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${host.tabs.size} ${if (host.tabs.size == 1) "tab" else "tabs"}",
                fontSize = 24.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDone) { Text("Done") }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(host.tabs, key = { _, t -> t.id }) { i, t ->
                TabCard(t, selected = i == host.currentIndex, onOpen = { host.select(i); onDone() }) {
                    host.closeTab(i)
                }
            }
        }
        host.justClosed?.let { closed ->
            LaunchedEffect(closed) {
                delay(6000)
                if (host.justClosed === closed) host.justClosed = null
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp).background(cs.surfaceContainerHigh, RoundedCornerShape(14.dp)).padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Tab closed", modifier = Modifier.weight(1f), fontSize = 14.sp)
                TextButton(onClick = { host.reopenClosed(); onDone() }) { Text("Undo") }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = { host.newTab(incognito = true); onDone() }, modifier = Modifier.weight(1f)) {
                Text("Incognito tab")
            }
            Button(onClick = { host.newTab(); onDone() }, modifier = Modifier.weight(1f)) { Text("New tab") }
        }
    }
}

@Composable
private fun TabCard(t: BrowserTab, selected: Boolean, onOpen: () -> Unit, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val site = t.siteHost?.removePrefix("www.") ?: ""
    Card(
        onClick = onOpen,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) cs.primary else cs.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t.title,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.weight(1f),
                )
                IconTap(onClick = onClose, modifier = Modifier.width(32.dp).height(32.dp)) {
                    CometIcon(Ic.CLOSE, cs.onSurfaceVariant, 16.dp)
                }
            }
            Box(
                Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (t.isStart || t.incognito) cs.surfaceVariant else tileColor(site)),
                contentAlignment = Alignment.Center,
            ) {
                if (t.isStart) {
                    Image(
                        painter = painterResource(R.drawable.comet_emblem),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.width(72.dp).height(44.dp),
                    )
                } else {
                    Text(
                        site.firstOrNull()?.uppercase() ?: "?",
                        color = if (t.incognito) cs.primary else Color.White,
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Text(
                (if (t.incognito) "Incognito · " else "") + (if (t.isStart) "Home" else site),
                fontSize = 12.sp,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
