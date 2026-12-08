package com.xdm.app.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import com.xdm.app.ai.LocalAi
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xdm.app.Settings
import com.xdm.app.ai.AiChat
import com.xdm.app.ai.AiImages
import com.xdm.app.ai.AiMsg
import com.xdm.app.ai.PickedImage
import kotlinx.coroutines.launch

/**
 * Comet AI chat. Text and photo questions go to the AI service picked in Settings.
 * [autoPick] opens the photo picker as soon as the page appears.
 */
@Composable
fun AiPage(autoPick: Boolean, onPickConsumed: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var setupDone by remember { mutableStateOf(Settings.aiReady()) }
    // As soon as the model finishes installing, open the chat.
    LaunchedEffect(LocalAi.present) { if (LocalAi.present) setupDone = true }
    var showHistory by remember { mutableStateOf(false) }
    if (showHistory) HistoryDialog(onClose = { showHistory = false })
    var input by remember { mutableStateOf(AiChat.takeDraft()) }
    var photo by remember { mutableStateOf<PickedImage?>(null) }
    val listState = rememberLazyListState()
    val msgs = AiChat.messages

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val p = AiImages.fromUri(ctx, uri)
                if (p != null) photo = p else Toast.makeText(ctx, "Couldn't open that photo", Toast.LENGTH_SHORT).show()
            }
        }
    }
    LaunchedEffect(Unit) {
        if (autoPick) {
            onPickConsumed()
            if (setupDone) pick.launch("image/*")
        }
    }
    LaunchedEffect(msgs.size, AiChat.busy) {
        if (msgs.isNotEmpty()) listState.animateScrollToItem(msgs.size)
    }

    Column(Modifier.fillMaxSize().background(cs.background).statusBarsPadding().imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTap(onClick = onBack) { CometIcon(Ic.BACK, cs.onSurface, 24.dp) }
            CometIcon(Ic.SPARKLE, cs.primary, 22.dp, filled = true)
            Text(
                "Comet AI",
                fontSize = 22.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            if (setupDone) {
                if (msgs.isNotEmpty()) TextButton(onClick = { AiChat.newChat() }) { Text("New chat") }
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconTap(onClick = { menu = true }) { CometIcon(Ic.MENU, cs.onSurfaceVariant, 22.dp) }
                    androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Previous chats") },
                            onClick = { menu = false; showHistory = true },
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Add Comet AI to home screen") },
                            onClick = { menu = false; addHomeShortcut(ctx) },
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("AI model settings") },
                            onClick = { menu = false; setupDone = false },
                        )
                    }
                }
            }
        }

        if (!setupDone) {
            SetupView(onDone = { setupDone = true })
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (msgs.isEmpty()) {
                    item {
                        EmptyState(
                            onPhoto = { pick.launch("image/*") },
                            onPrompt = { input = it },
                        )
                    }
                }
                items(msgs) { m -> Bubble(m) }
                item {
                    if (AiChat.busy) {
                        Text("Thinking…", color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
                    } else {
                        Spacer(Modifier.height(1.dp))
                    }
                }
            }
            InputBar(
                input = input,
                onInput = { input = it },
                photo = photo,
                onClearPhoto = { photo = null },
                onPickPhoto = { pick.launch("image/*") },
                onSend = {
                    AiChat.send(input, photo)
                    input = ""
                    photo = null
                },
            )
        }
    }
}

@Composable
private fun SetupView(onDone: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Set up Comet AI", fontSize = 24.sp, fontWeight = FontWeight.Medium)
        AiSetup()
        Button(onClick = onDone, enabled = Settings.aiReady(), modifier = Modifier.fillMaxWidth()) {
            Text("Save and start")
        }
        Text(
            if (Settings.aiMode == "local") "On-phone mode keeps your questions on this device."
            else "Online mode sends your questions, photos and page text straight from your phone to the service you choose above, and you pay that service directly.",
            fontSize = 13.sp,
            color = cs.onSurfaceVariant,
            lineHeight = 19.sp,
        )
    }
}

/** Where Comet AI runs: on this phone (no key) or online with the user's own key. Used here and in Settings. */
@Composable
fun AiSetup(modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LocalSetup()
    }
}

private const val SMALL_MODEL =
    "https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct/resolve/main/Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task"
private const val BIG_MODEL =
    "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.task"

@Composable
private fun LocalSetup() {
    val cs = MaterialTheme.colorScheme
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) LocalAi.importFrom(uri)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Runs on your phone: no account, no key, and it works offline once the model is installed. Text questions only. " +
                "A phone-sized model is not as strong as the big online ones, so check important answers.",
            fontSize = 13.sp, color = cs.onSurfaceVariant, lineHeight = 19.sp,
        )
        if (LocalAi.present) {
            Text("Model installed (${LocalAi.sizeText()}).", fontWeight = FontWeight.Medium)
            OutlinedButton(onClick = { LocalAi.delete() }, enabled = !LocalAi.busy) { Text("Remove model") }
        } else {
            Text("Install a model once. If the connection drops, tap Download again and it continues where it stopped.", fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { Settings.aiModelUrl = SMALL_MODEL; Settings.save(); LocalAi.download(SMALL_MODEL, "") },
                    enabled = !LocalAi.busy,
                ) { Text("Small \u00b7 550 MB") }
                Button(
                    onClick = { Settings.aiModelUrl = BIG_MODEL; Settings.save(); LocalAi.download(BIG_MODEL, "") },
                    enabled = !LocalAi.busy,
                ) { Text("Better \u00b7 1.6 GB") }
            }
            Text(
                "Small answers fast and uses little data, but is basic. Better is smarter and gives fuller answers. Both are Qwen 2.5 models (Apache 2.0).",
                fontSize = 13.sp, color = cs.onSurfaceVariant, lineHeight = 19.sp,
            )
            OutlinedTextField(
                value = Settings.aiModelUrl,
                onValueChange = { Settings.aiModelUrl = it.trim(); Settings.save() },
                label = { Text("Or another model address (.task)") },
                singleLine = true,
                supportingText = { Text("A direct https link to a MediaPipe LLM model file (.task), for example one from huggingface.co/litert-community.") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = Settings.aiHfToken,
                onValueChange = { Settings.aiHfToken = it.trim(); Settings.save() },
                label = { Text("Hugging Face token (only if the model needs a login)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { LocalAi.download(Settings.aiModelUrl, Settings.aiHfToken) },
                    enabled = !LocalAi.busy && Settings.aiModelUrl.isNotBlank(),
                ) { Text("Download / continue") }
                OutlinedButton(onClick = { picker.launch("*/*") }, enabled = !LocalAi.busy) { Text("Import file") }
                if (LocalAi.busy) OutlinedButton(onClick = { LocalAi.cancel() }) { Text("Cancel") }
            }
        }
        if (LocalAi.busy) {
            if (LocalAi.progress >= 0f) LinearProgressIndicator(progress = { LocalAi.progress }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (LocalAi.note.isNotEmpty()) Text(LocalAi.note, fontSize = 13.sp, color = cs.onSurfaceVariant)
    }
}

@Composable
private fun OnlineSetup() {
    val modifier = Modifier
    var showKey by remember { mutableStateOf(false) }
    val openAi = Settings.aiProvider == "openai"
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Service", fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !openAi,
                onClick = { Settings.setProvider("anthropic") },
                label = { Text("Anthropic (Claude)") },
            )
            FilterChip(
                selected = openAi,
                onClick = { Settings.setProvider("openai") },
                label = { Text("OpenAI-compatible") },
            )
        }
        OutlinedTextField(
            value = Settings.aiKey,
            onValueChange = { Settings.aiKey = it.trim(); Settings.save() },
            label = { Text("API key") },
            singleLine = true,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Hide" else "Show") } },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = Settings.aiModel,
            onValueChange = { Settings.aiModel = it.trim(); Settings.save() },
            label = { Text("Model name") },
            singleLine = true,
            supportingText = {
                Text(
                    if (openAi) "For example gpt-4o-mini, or any model your service offers. It must accept photos to answer about them."
                    else "Default is ${Settings.defaultModel("anthropic")}. Change it if your account uses another model."
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (openAi) {
            OutlinedTextField(
                value = Settings.aiBase,
                onValueChange = { Settings.aiBase = it.trim(); Settings.save() },
                label = { Text("Service address") },
                singleLine = true,
                supportingText = { Text("Ends in /v1. Works with OpenAI, OpenRouter, Groq, Ollama and others that copy the OpenAI format.") },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun EmptyState(onPhoto: () -> Unit, onPrompt: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(top = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CometIcon(Ic.SPARKLE, cs.primary, 44.dp, filled = true)
        Text("Ask Comet AI", fontSize = 26.sp, fontWeight = FontWeight.Medium)
        Text(
            "Ask a question, or add a photo and ask about it.",
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { onPrompt("Explain in simple words: ") }, modifier = Modifier.fillMaxWidth()) {
            Text("Explain something simply")
        }
        OutlinedButton(onClick = { onPrompt("Help me write a short, polite message to ") }, modifier = Modifier.fillMaxWidth()) {
            Text("Help me write a message")
        }
    }
}

@Composable
private fun Bubble(m: AiMsg) {
    val cs = MaterialTheme.colorScheme
    val mine = m.role == "user"
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            Modifier.widthIn(max = 330.dp).clip(RoundedCornerShape(18.dp))
                .background(if (mine) cs.primary else cs.surfaceVariant).padding(12.dp),
        ) {
            m.preview?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Your photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).clip(RoundedCornerShape(10.dp)),
                )
                if (m.text.isNotBlank()) Spacer(Modifier.height(8.dp))
            }
            if (m.text.isNotBlank()) {
                SelectionContainer {
                    Text(
                        if (mine) AnnotatedString(m.text) else formatAnswer(m.text),
                        color = when {
                            mine -> cs.onPrimary
                            m.isError -> cs.error
                            else -> cs.onSurface
                        },
                        fontSize = 16.sp,
                        lineHeight = 23.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun InputBar(
    input: String,
    onInput: (String) -> Unit,
    photo: PickedImage?,
    onClearPhoto: () -> Unit,
    onPickPhoto: () -> Unit,
    onSend: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val canSend = !AiChat.busy && (input.isNotBlank() || photo != null)
    Column(Modifier.fillMaxWidth().background(cs.surface).navigationBarsPadding()) {
        HorizontalDivider(color = cs.outlineVariant)
        AiChat.pageTitle?.let { title ->
            Row(
                Modifier.padding(start = 12.dp, top = 8.dp).clip(RoundedCornerShape(16.dp))
                    .background(cs.primaryContainer).padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Page: ${title.take(36)}",
                    fontSize = 13.sp,
                    color = cs.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 260.dp),
                )
                IconTap(onClick = { AiChat.clearPage() }, modifier = Modifier.size(30.dp)) {
                    CometIcon(Ic.CLOSE, cs.onPrimaryContainer, 14.dp)
                }
            }
        }
        if (photo != null) {
            Row(Modifier.padding(start = 12.dp, top = 8.dp), verticalAlignment = Alignment.Top) {
                Image(
                    bitmap = photo.preview.asImageBitmap(),
                    contentDescription = "Attached photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)),
                )
                IconTap(onClick = onClearPhoto, modifier = Modifier.size(30.dp)) {
                    CometIcon(Ic.CLOSE, cs.onSurfaceVariant, 16.dp)
                }
            }
        }
        Row(Modifier.padding(horizontal = 6.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(cs.surfaceVariant)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                if (input.isEmpty()) Text("Ask Comet AI", color = cs.onSurfaceVariant, fontSize = 16.sp)
                BasicTextField(
                    value = input,
                    onValueChange = onInput,
                    maxLines = 5,
                    textStyle = TextStyle(color = cs.onSurface, fontSize = 16.sp),
                    cursorBrush = SolidColor(cs.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            IconTap(
                enabled = AiChat.busy || canSend,
                onClick = { if (AiChat.busy) AiChat.stop() else onSend() },
            ) {
                CometIcon(
                    if (AiChat.busy) Ic.CLOSE else Ic.SEND,
                    if (AiChat.busy || canSend) cs.primary else cs.outline,
                    26.dp,
                )
            }
        }
    }
}

/** Light clean-up of an answer: **bold**, "- " bullets, and heading marks. Everything else stays as text. */
fun formatAnswer(src: String): AnnotatedString = buildAnnotatedString {
    val bold = Regex("\\*\\*(.+?)\\*\\*")
    val lines = src.lines()
    lines.forEachIndexed { i, raw ->
        val t = raw.trimStart()
        val line = when {
            t.startsWith("- ") || t.startsWith("* ") -> "• " + t.drop(2)
            t.startsWith("#") -> t.trimStart('#').trim()
            else -> raw
        }
        var idx = 0
        for (m in bold.findAll(line)) {
            append(line.substring(idx, m.range.first).replace("`", ""))
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(m.groupValues[1]) }
            idx = m.range.last + 1
        }
        append(line.substring(idx).replace("`", ""))
        if (i < lines.lastIndex) append("\n")
    }
}


/** Puts a "Comet AI" icon on the phone's home screen that opens straight into the chat. */
private fun addHomeShortcut(ctx: android.content.Context) {
    val ok = androidx.core.content.pm.ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)
    if (!ok) {
        Toast.makeText(ctx, "This phone's launcher can't add shortcuts from here", Toast.LENGTH_LONG).show()
        return
    }
    val intent = android.content.Intent(ctx, com.xdm.app.MainActivity::class.java)
        .setAction(com.xdm.app.Launch.OPEN_AI)
    val info = androidx.core.content.pm.ShortcutInfoCompat.Builder(ctx, "comet-ai")
        .setShortLabel("Comet AI")
        .setLongLabel("Comet AI")
        .setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(ctx, com.xdm.app.R.mipmap.ic_launcher))
        .setIntent(intent)
        .build()
    androidx.core.content.pm.ShortcutManagerCompat.requestPinShortcut(ctx, info, null)
}

@Composable
private fun HistoryDialog(onClose: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Previous chats") },
        text = {
            if (com.xdm.app.ai.ChatStore.chats.isEmpty()) {
                Text("No saved chats yet.")
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(com.xdm.app.ai.ChatStore.chats.toList(), key = { it.id }) { c ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                c.title,
                                maxLines = 2,
                                modifier = Modifier.weight(1f).clickable { AiChat.open(c); onClose() }.padding(vertical = 12.dp),
                            )
                            TextButton(onClick = { com.xdm.app.ai.ChatStore.delete(c.id) }) { Text("Delete") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}
