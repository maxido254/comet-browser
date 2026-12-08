package com.xdm.app.ai

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Comet AI that runs on the phone itself. No account, no key, and once the model file is on the phone
 * it works with no internet at all. Questions never leave the device.
 *
 * The model is a file (".litertlm") that is stored in the app's private storage. A small model is
 * less capable than the big online ones, which is the trade for privacy and offline use.
 */
object LocalAi {
    private lateinit var appCtx: Context
    private lateinit var file: File

    var busy by mutableStateOf(false)       // downloading or importing
    var progress by mutableFloatStateOf(-1f) // 0..1, or -1 when unknown
    var note by mutableStateOf("")
    var present by mutableStateOf(false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private val mutex = Mutex()
    private var engine: LlmInference? = null
    private val idle = Handler(Looper.getMainLooper())
    private val ui = Handler(Looper.getMainLooper())

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        file = File(File(appCtx.filesDir, "models").apply { mkdirs() }, "comet-brain.task")
        present = file.exists() && file.length() > 0
    }

    /** True when the installed model is the bigger one, which can take longer questions. */
    fun isBig(): Boolean = present && file.length() > 1_000_000_000L

    fun sizeText(): String = if (present) "%.1f GB".format(file.length() / 1e9) else ""

    fun delete() {
        job?.cancel()
        scope.launch(Dispatchers.IO) {
            mutex.withLock { closeEngine() }
            file.delete()
            withContext(Dispatchers.Main) { present = false; busy = false; note = "Removed." }
        }
    }

    fun cancel() { job?.cancel() }

    /** Copies a model file the user picked from their phone. */
    fun importFrom(uri: Uri) {
        if (busy) return
        busy = true; progress = -1f; note = "Copying the model…"
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val tmp = File(file.parentFile, "import.part")
                    appCtx.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out, 1 shl 20) }
                    } ?: throw IOException("Cannot open that file")
                    mutex.withLock { closeEngine() }
                    file.delete()
                    if (!tmp.renameTo(file)) throw IOException("Could not store the model")
                }
                present = true; note = "Model ready."
            } catch (e: CancellationException) {
                note = "Cancelled."
            } catch (e: Exception) {
                note = e.message ?: "Could not import the model."
            } finally {
                busy = false
            }
        }
    }

    /** Downloads the model from [url] (optionally with a Hugging Face token for models that need a login). */
    fun download(url: String, token: String) {
        if (busy) return
        if (!url.startsWith("https://")) { note = "The address must start with https://"; return }
        busy = true; progress = 0f; note = "Downloading…"
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val tmp = File(file.parentFile, "download.part")
                    val marker = File(file.parentFile, "download.part.url")
                    // Keep a half-finished download so a dropped connection continues instead of starting over.
                    if (tmp.exists() && (!marker.exists() || marker.readText() != url)) tmp.delete()
                    marker.writeText(url)
                    val have = if (tmp.exists()) tmp.length() else 0L
                    val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
                    val req = Request.Builder().url(url).apply {
                        if (token.isNotBlank() && url.contains("huggingface.co")) header("Authorization", "Bearer $token")
                        if (have > 0) header("Range", "bytes=$have-")
                    }.build()
                    client.newCall(req).execute().use { r ->
                        if (r.code == 401 || r.code == 403) throw IOException("Download failed. Try the other size.")
                        if (r.code == 416) return@use // already complete
                        if (!r.isSuccessful) throw IOException("Download failed (HTTP ${r.code})")
                        val resumed = r.code == 206
                        if (!resumed && tmp.exists()) tmp.delete()
                        val start = if (resumed) have else 0L
                        val total = (r.body!!.contentLength().takeIf { it > 0 } ?: -1L).let { if (it > 0) it + start else -1L }
                        r.body!!.byteStream().use { input ->
                            java.io.FileOutputStream(tmp, resumed).use { out ->
                                val buf = ByteArray(256 * 1024)
                                var done = start
                                var lastTick = 0L
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    done += n
                                    val now = System.currentTimeMillis()
                                    if (now - lastTick > 500) {
                                        lastTick = now
                                        val p = if (total > 0) done.toFloat() / total else -1f
                                        withContext(Dispatchers.Main) { progress = p; note = "Downloading\u2026 %.0f MB".format(done / 1e6) }
                                    }
                                }
                            }
                        }
                    }
                    marker.delete()
                    mutex.withLock { closeEngine() }
                    file.delete()
                    if (!tmp.renameTo(file)) throw IOException("Could not store the model")
                }
                present = true; note = "Model ready."
            } catch (e: CancellationException) {
                note = "Paused. Tap Download to continue where it stopped."
            } catch (e: Exception) {
                note = (e.message ?: "Download failed.") + " Tap Download to continue where it stopped."
            } finally {
                busy = false
            }
        }
    }

    /** Keeps the model download running when you leave the app, with a notification showing progress. */
    private fun keepAlive() {
        com.xdm.app.Background.maybeAsk(appCtx)
        try {
            androidx.core.content.ContextCompat.startForegroundService(
                appCtx,
                android.content.Intent(appCtx, com.xdm.app.DownloadService::class.java).setAction(com.xdm.app.Notifier.ACTION_MODEL),
            )
        } catch (_: Exception) { }
    }

    private fun closeEngine() {
        try { engine?.close() } catch (_: Exception) { }
        engine = null
    }

    private fun scheduleRelease() {
        idle.removeCallbacksAndMessages(null)
        // The model takes a lot of memory, so let it go a couple of minutes after the last answer.
        idle.postDelayed({ scope.launch(Dispatchers.Default) { mutex.withLock { closeEngine() } } }, 2 * 60 * 1000L)
    }

    /** Asks the engine to stop writing. Done by name so it works across library versions. */
    private fun stopNative(eng: LlmInference) {
        try { eng.javaClass.getMethod("cancelGenerateResponseAsync").invoke(eng) } catch (_: Throwable) { }
    }

    /** Answers [prompt]. [onText] receives the answer so far, so it can appear as it is written. */
    suspend fun ask(prompt: String, onText: (String) -> Unit): String = withContext(Dispatchers.Default) {
        if (!present) throw IOException("Comet AI isn't downloaded yet.")
        mutex.withLock {
            idle.removeCallbacksAndMessages(null)
            val eng = try {
                engine ?: LlmInference.createFromOptions(
                    appCtx,
                    LlmInference.LlmInferenceOptions.builder()
                        .setModelPath(file.absolutePath)
                        .setMaxTokens(if (isBig()) 2560 else 1280)
                        .build(),
                ).also { engine = it }
            } catch (t: Throwable) {
                closeEngine()
                throw IOException("Not enough memory to run this one. Remove it and download the smaller version.")
            }
            val sb = StringBuilder()
            val first = kotlinx.coroutines.CompletableDeferred<Unit>()
            val done = kotlinx.coroutines.CompletableDeferred<Unit>()
            try {
                eng.generateResponseAsync(prompt) { part, fin ->
                    sb.append(part)
                    if (!first.isCompleted) first.complete(Unit)
                    val snap = sb.toString()
                    ui.post { onText(snap) }
                    if (fin) done.complete(Unit)
                }
                if (kotlinx.coroutines.withTimeoutOrNull(150_000) { first.await() } == null) {
                    stopNative(eng); closeEngine()
                    throw IOException("Comet AI couldn't start on this phone. Remove it and download the smaller version.")
                }
                if (kotlinx.coroutines.withTimeoutOrNull(600_000) { done.await() } == null) {
                    stopNative(eng); closeEngine()
                }
            } catch (e: CancellationException) {
                // Stopped by the user: make sure nothing keeps running in the background.
                stopNative(eng); closeEngine()
                throw e
            } catch (e: IOException) {
                throw e
            } catch (t: Throwable) {
                closeEngine()
                throw IOException("Comet AI stopped working. Try again.")
            }
            scheduleRelease()
            sb.toString().trim()
        }
    }
}
