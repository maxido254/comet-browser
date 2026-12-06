package com.xdm.app

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.xdm.app.engine.SegmentedDownloader
import com.xdm.app.engine.TorrentEngine
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.UUID

/** Owns every download, independent of the UI. The foreground service keeps the process alive. */
object DownloadHub {
    enum class Kind { HTTP, TORRENT }
    enum class State { RUNNING, PAUSED, DONE, FAILED }

    data class Item(
        val id: String,
        val source: String,
        val name: String,
        val kind: Kind,
        val connections: Int,
        val headers: Map<String, String> = emptyMap(),
        val done: Long = 0,
        val total: Long = 0,
        val speed: Long = 0,
        val peers: Int = 0,
        val state: State = State.RUNNING,
        val error: String? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = mutableMapOf<String, Job>()
    private val http = SegmentedDownloader()
    private val torrents = TorrentEngine()

    private val _items = MutableStateFlow<List<Item>>(emptyList())
    val items: StateFlow<List<Item>> = _items.asStateFlow()

    fun add(
        ctx: Context,
        input: String,
        dir: File,
        connections: Int,
        headers: Map<String, String> = emptyMap(),
        fileName: String? = null,
    ) {
        val text = input.trim()
        if (text.isEmpty()) return
        val kind = if (text.startsWith("magnet:", ignoreCase = true)) Kind.TORRENT else Kind.HTTP
        val name = if (kind == Kind.TORRENT) "Fetching torrent info" else (fileName ?: guessName(text)).replace('/', '_')
        val item = Item(UUID.randomUUID().toString(), text, name, kind, connections, headers)
        _items.update { it + item }
        start(ctx, item, dir)
    }

    fun pause(id: String) {
        jobs.remove(id)?.cancel()
        update(id) { it.copy(state = State.PAUSED, speed = 0) }
    }

    fun resume(ctx: Context, id: String, dir: File) {
        val item = _items.value.firstOrNull { it.id == id } ?: return
        update(id) { it.copy(state = State.RUNNING, error = null) }
        start(ctx, item, dir)
    }

    private fun start(ctx: Context, item: Item, dir: File) {
        ContextCompat.startForegroundService(ctx, Intent(ctx, DownloadService::class.java))
        dir.mkdirs()
        jobs[item.id] = scope.launch {
            try {
                when (item.kind) {
                    Kind.HTTP -> http.download(item.source, File(dir, item.name), item.connections, item.headers) { p ->
                        update(item.id) { it.copy(done = p.done, total = p.total, speed = p.bytesPerSec) }
                    }
                    Kind.TORRENT -> torrents.downloadMagnet(item.source, dir) { s ->
                        update(item.id) {
                            it.copy(name = s.name, done = s.done, total = s.total, speed = s.bytesPerSec, peers = s.peers)
                        }
                    }
                }
                update(item.id) { it.copy(state = State.DONE, speed = 0) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                update(item.id) { it.copy(state = State.FAILED, speed = 0, error = e.message) }
            } finally {
                if (_items.value.none { it.state == State.RUNNING }) {
                    ctx.stopService(Intent(ctx, DownloadService::class.java))
                }
            }
        }
    }

    private fun update(id: String, f: (Item) -> Item) =
        _items.update { list -> list.map { if (it.id == id) f(it) else it } }

    private fun guessName(url: String): String =
        url.substringBefore('?').substringAfterLast('/').ifBlank { "download.bin" }
}
