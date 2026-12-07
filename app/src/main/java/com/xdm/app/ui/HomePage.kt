package com.xdm.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xdm.app.Library
import com.xdm.app.News
import com.xdm.app.Settings

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomePage(
    incognito: Boolean,
    isolated: Boolean,
    onSearch: (String) -> Unit,
    onAsk: (String) -> Unit,
    onAskPhoto: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<Library.Entry?>(null) }
    var expanded by remember { mutableStateOf(false) }
    val showNews = !incognito && Settings.newsOn

    LaunchedEffect(showNews, Settings.newsFeed) {
        if (showNews) News.load(Settings.newsFeed)
    }

    LazyColumn(
        Modifier.fillMaxSize().background(cs.background),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text(
                if (incognito) "Incognito" else "Search with Comet",
                fontSize = 30.sp,
                fontWeight = FontWeight.Medium,
                color = if (incognito) cs.primary else cs.onBackground,
            )
        }

        // Search or ask
        item {
            Row(
                Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(28.dp))
                    .background(cs.surfaceVariant).padding(start = 18.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CometIcon(Ic.SEARCH, cs.primary, 24.dp)
                Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    if (query.isEmpty()) {
                        Text("Search or ask Comet", color = cs.onSurfaceVariant, fontSize = 17.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = cs.onSurface, fontSize = 17.sp),
                        cursorBrush = SolidColor(cs.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) onSearch(query) }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                IconTap(onClick = { onAsk(query) }) {
                    CometIcon(Ic.SPARKLE, cs.primary, 24.dp)
                }
            }
        }

        // Comet AI entry points
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = { onAsk(query) }, modifier = Modifier.weight(1f)) {
                    CometIcon(Ic.SPARKLE, cs.primary, 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Ask Comet AI", maxLines = 1)
                }
                OutlinedButton(onClick = onAskPhoto, modifier = Modifier.weight(1f)) {
                    CometIcon(Ic.PHOTO, cs.primary, 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Ask with a photo", maxLines = 1)
                }
            }
        }

        if (incognito) {
            item {
                Text(
                    if (isolated) {
                        "Comet won't save history, cookies or site data from incognito tabs. They are wiped when the last one closes."
                    } else {
                        "Comet won't save history from incognito tabs. This device's WebView can't keep their cookies separate, so sites may still share cookies with your normal tabs."
                    },
                    color = cs.onSurfaceVariant,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                )
            }
        } else {
            // Shortcuts
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Shortcuts", color = cs.onSurfaceVariant, fontSize = 16.sp)
                    if (Library.shortcuts.isEmpty()) {
                        Text(
                            "Open a site, then choose Add to shortcuts in the menu.",
                            color = cs.onSurfaceVariant,
                            fontSize = 14.sp,
                        )
                    }
                    Library.shortcuts.chunked(4).forEach { rowItems ->
                        Row(Modifier.fillMaxWidth()) {
                            rowItems.forEach { s ->
                                Column(
                                    Modifier.weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .combinedClickable(onClick = { onOpen(s.url) }, onLongClick = { removing = s })
                                        .padding(vertical = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Box(
                                        Modifier.size(56.dp).clip(CircleShape).background(tileColor(s.url)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            s.title.firstOrNull()?.uppercase() ?: "?",
                                            color = Color.White,
                                            fontSize = 24.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    Text(
                                        s.title,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
                                    )
                                }
                            }
                            repeat(4 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }

        // Top stories
        if (showNews) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Top stories",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "Show less" else "See all")
                    }
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(News.feeds) { f ->
                        FilterChip(
                            selected = Settings.newsFeed == f.key,
                            onClick = { Settings.newsFeed = f.key; Settings.save() },
                            label = { Text(f.label) },
                        )
                    }
                }
            }
            val stories = News.stories
            if (stories.isEmpty()) {
                item {
                    if (News.loading) {
                        Text("Loading stories…", color = cs.onSurfaceVariant)
                    } else {
                        Column {
                            Text("Can't load stories right now.", color = cs.onSurfaceVariant)
                            TextButton(onClick = { News.load(Settings.newsFeed, true) }) { Text("Try again") }
                        }
                    }
                }
            } else {
                items(if (expanded) stories else stories.take(4)) { s -> StoryCard(s, onOpen) }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }

    removing?.let { s ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${s.title}?") },
            text = { Text("It will no longer show on the home screen.") },
            confirmButton = {
                TextButton(onClick = { Library.toggleShortcut(s.title, s.url); removing = null }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun StoryCard(s: News.Story, onOpen: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        onClick = { onOpen(s.link) },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(1.dp, cs.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (s.images.isNotEmpty()) {
                RemoteImage(s.images, Modifier.size(width = 104.dp, height = 88.dp).clip(RoundedCornerShape(10.dp)))
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    s.title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 21.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOf(s.source, News.timeAgo(s.published)).filter { it.isNotEmpty() }.joinToString(" • "),
                    fontSize = 12.sp,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}
