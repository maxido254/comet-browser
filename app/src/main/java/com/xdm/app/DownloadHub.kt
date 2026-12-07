package com.xdm.app

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.ContextCompat
import com.xdm.app.engine.SegmentedDownloader
import com.xdm.app.engine.TorrentEngine
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Owns every download, independent of the UI. The foreground service keeps the process alive.
 *
 * Queue: at most [maxActive] downloads run at once. Everything else waits in QUEUED, in the
 * order it was added, and starts by itself when a slot frees up.
 */
object DownloadHub {
    enum class Kind { HTTP, TORRENT }
    enum class State { QUEUED, RUNNING, PAUSED, DONE, FAILED }

    data class Item(
        val id: String,
        /** A link, a magnet link, or the path of a saved .torrent file. */
        val source: String,
        val name: String,
        val kind: Kind,
        val connections: Int,
        val headers: Map<String, String> = emptyMap(),
        val done: Long = 0,
        val total: Long = 0,
        val speed: Long = 0,
        val peers: Int = 0,
        val state: State = State.QUEUED,
        val error: String? = null,
        /** Downloads started from an incognito tab are never written to disk as history. */
        val incognito: Boolean = false,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = mutableMapOf<String, Job>()
    private val http = SegmentedDownloader()
    private val torrents = TorrentEngine()
    private val fetcher = OkHttpClient()

    private lateinit var appCtx: Context
    private lateinit var dir: File
    private lateinit var prefs: SharedPreferences

    private val _items = MutableStateFlow<List<Item>>(emptyList())
    val items: StateFlow<List<Item>> = _items.asStateFlow()

    private val _maxActive = MutableStateFlow(3)
    val maxActive: StateFlow<Int> = _maxActive.asStateFlow()

    /** Call once, from MainActivity.onCreate. */
    @OptIn(FlowPreview::class)
    fun init(ctx: Context, downloadDir: File) {
        if (::appCtx.isInitialized) return
        appCtx = ctx.applicationContext
        dir = downloadDir
        prefs = appCtx.getSharedPreferences("comet_downloads", Context.MODE_PRIVATE)
        _maxActive.value = prefs.getInt("max_active", 3).coerceIn(1, 8)
        _items.value = load()
        scope.launch { _items.sample(2000).collect { save(it) } }
    }

    // ---- adding ----------------------------------------------------------------------

    fun add(
        input: String,
        connections: Int,
        headers: Map<String, String> = emptyMap(),
        fileName: String? = null,
        incognito: Boolean = false,
    ) {
        val text = input.trim()
        if (text.isEmpty()) return
        val isMagnet = text.startsWith("magnet:", ignoreCase = true)
        if (!isMagnet && text.substringBefore('?').endsWith(".torrent", ignoreCase = true)) {
            addTorrentFromUrl(text, headers, incognito)
            return
        }
        val kind = if (isMagnet) Kind.TORRENT else Kind.HTTP
        val name = if (isMagnet) "Fetching torrent info"
        else uniqueName((fileName ?: guessName(text)).replace('/', '_'))
        val item = Item(
            id = UUID.randomUUID().toString(), source = text, name = name, kind = kind,
            connections = connections, headers = headers, incognito = incognito,
        )
        _items.update { it + item }
        pump()
    }

    /** A .torrent file picked from storage or opened from another app. */
    fun addTorrentFromUri(uri: Uri) {
        scope.launch(Dispatchers.IO) {
            try {
                val bytes = appCtx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IOException("Cannot open the file")
                addTorrentBytes(bytes)
            } catch (e: Exception) {
                addFailed("Torrent file", e.message ?: "Could not read the torrent file")
            }
        }
    }

    /** A link to a .torrent file. Fetched first, then queued like any other torrent. */
    fun addTorrentFromUrl(url: String, headers: Map<String, String> = emptyMap(), incognito: Boolean = false) {
        scope.launch(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(url).apply {
                    headers.forEach { (k, v) -> header(k, v) }
                }.build()
                val bytes = fetcher.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    r.body!!.bytes()
                }
                if (bytes.size > 16 * 1024 * 1024) throw IOException("That file is too large to be a .torrent")
                addTorrentBytes(bytes, incognito)
            } catch (e: Exception) {
                addFailed(guessName(url), e.message ?: "Could not fetch the torrent file")
            }
        }
    }

    private fun addTorrentBytes(bytes: ByteArray, incognito: Boolean = false) {
        val meta = TorrentEngine.inspect(bytes)
        val folder = File(appCtx.filesDir, "torrents").apply { mkdirs() }
        val saved = File(folder, "${UUID.randomUUID()}.torrent")
        saved.writeBytes(bytes)
        val item = Item(
            id = UUID.randomUUID().toString(), source = saved.absolutePath, name = meta.name,
            kind = Kind.TORRENT, connections = 0, total = meta.size, incognito = incognito,
        )
        _items.update { it + item }
        pump()
    }

    private fun addFailed(name: String, message: String) {
        val item = Item(
            id = UUID.randomUUID().toString(), source = "", name = name, kind = Kind.TORRENT,
            connections = 0, state = State.FAILED, error = message,
        )
        _items.update { it + item }
    }

    // ---- controls --------------------------------------------------------------------

    fun pause(id: String) {
        val item = _items.value.firstOrNull { it.id == id } ?: return
        if (item.state != State.RUNNING && item.state != State.QUEUED) return
        update(id) { it.copy(state = State.PAUSED, speed = 0) }
        synchronized(this) { jobs.remove(id) }?.cancel()
        pump()
    }

    fun resume(id: String) {
        val item = _items.value.firstOrNull { it.id == id } ?: return
        if (item.state != State.PAUSED && item.state != State.FAILED) return
        if (item.source.isEmpty()) return // a failed .torrent read has nothing to resume
        update(id) { it.copy(state = State.QUEUED, error = null) }
        pump()
    }

    fun pauseAll() {
        _items.value.filter { it.state == State.RUNNING || it.state == State.QUEUED }.forEach { pause(it.id) }
    }

    fun resumeAll() {
        _items.value.filter { it.state == State.PAUSED || it.state == State.FAILED }.forEach { resume(it.id) }
    }

    /** Takes a download out of the list. Unfinished HTTP downloads lose their partial file. */
    fun remove(id: String) {
        val item = _items.value.firstOrNull { it.id == id } ?: return
        synchronized(this) { jobs.remove(id) }?.cancel()
        _items.update { list -> list.filterNot { it.id == id } }
        if (item.state != State.DONE && item.kind == Kind.HTTP) {
            File(dir, item.name).delete()
            File(dir, item.name + ".maxx").delete()
        }
        pump()
    }

    fun clearFinished() {
        _items.update { list -> list.filterNot { it.state == State.DONE } }
    }

    fun setMaxActive(n: Int) {
        _maxActive.value = n.coerceIn(1, 8)
        prefs.edit().putInt("max_active", _maxActive.value).apply()
        pump()
    }

    // ---- queue -----------------------------------------------------------------------

    /** Starts queued downloads, oldest first, until every slot is busy. */
    @Synchronized
    private fun pump() {
        val list = _items.value
        var free = _maxActive.value - list.count { it.state == State.RUNNING }
        for (item in list) {
            if (free <= 0) break
            if (item.state == State.QUEUED) {
                update(item.id) { it.copy(state = State.RUNNING, error = null) }
                launchJob(item)
                free--
            }
        }
    }

    private fun launchJob(item: Item) {
        try {
            ContextCompat.startForegroundService(appCtx, Intent(appCtx, DownloadService::class.java))
        } catch (_: Exception) {
            // Android can refuse a foreground start from the background; the download still runs
            // while the process lives.
        }
        dir.mkdirs()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            try {
                when (item.kind) {
                    Kind.HTTP -> http.download(item.source, File(dir, item.name), item.connections, item.headers, Settings.autoTune) { p ->
                        progress(item.id) { it.copy(done = p.done, total = p.total, speed = p.bytesPerSec) }
                    }
                    Kind.TORRENT -> torrents.downloadTorrent(item.source, dir) { s ->
                        progress(item.id) {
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
                synchronized(this@DownloadHub) { if (jobs[item.id] === self) jobs.remove(item.id) }
                pump()
                stopServiceIfIdle()
            }
        }
        synchronized(this) { jobs[item.id] = job }
        job.start()
    }

    private fun stopServiceIfIdle() {
        if (_items.value.none { it.state == State.RUNNING || it.state == State.QUEUED }) {
            appCtx.stopService(Intent(appCtx, DownloadService::class.java))
        }
    }

    private fun update(id: String, f: (Item) -> Item) =
        _items.update { list -> list.map { if (it.id == id) f(it) else it } }

    /** Progress ticks only apply while the item is running, so a late tick cannot undo a pause. */
    private fun progress(id: String, f: (Item) -> Item) =
        _items.update { list -> list.map { if (it.id == id && it.state == State.RUNNING) f(it) else it } }

    // ---- names -----------------------------------------------------------------------

    private fun uniqueName(name: String): String {
        val taken = _items.value.map { it.name }.toSet()
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        val base = name.removeSuffix(ext)
        var candidate = name
        var n = 1
        while (candidate in taken || File(dir, candidate).exists()) {
            candidate = "$base ($n)$ext"
            n++
        }
        return candidate
    }

    private fun guessName(url: String): String =
        url.substringBefore('?').substringAfterLast('/').ifBlank { "download.bin" }

    // ---- saving the list across restarts ------------------------------------------------

    private fun save(list: List<Item>) {
        val arr = JSONArray()
        list.filterNot { it.incognito }.forEach { i ->
            arr.put(
                JSONObject().apply {
                    put("id", i.id)
                    put("source", i.source)
                    put("name", i.name)
                    put("kind", i.kind.name)
                    put("connections", i.connections)
                    put("headers", JSONObject(i.headers))
                    put("done", i.done)
                    put("total", i.total)
                    put("state", i.state.name)
                    put("error", i.error ?: JSONObject.NULL)
                }
            )
        }
        prefs.edit().putString("items", arr.toString()).apply()
    }

    /** Anything that was running or queued when the app died comes back paused. */
    private fun load(): List<Item> {
        val raw = prefs.getString("items", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { n ->
                val o = arr.getJSONObject(n)
                val hdr = o.optJSONObject("headers")
                val headers = buildMap<String, String> {
                    hdr?.let { h -> h.keys().forEach { k -> put(k, h.getString(k)) } }
                }
                val saved = State.valueOf(o.getString("state"))
                Item(
                    id = o.getString("id"),
                    source = o.getString("source"),
                    name = o.getString("name"),
                    kind = Kind.valueOf(o.getString("kind")),
                    connections = o.getInt("connections"),
                    headers = headers,
                    done = o.getLong("done"),
                    total = o.getLong("total"),
                    state = if (saved == State.RUNNING || saved == State.QUEUED) State.PAUSED else saved,
                    error = if (o.isNull("error")) null else o.getString("error"),
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
