package com.xdm.app.engine

import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.SettingsPack
import com.frostwire.jlibtorrent.TorrentInfo
import kotlinx.coroutines.*
import java.io.File

/**
 * Torrent downloads on top of libtorrent (jlibtorrent).
 *
 * Tuned for throughput: many peer connections, no rate cap. How many torrents run at once
 * is decided by DownloadHub's queue, not here.
 * Method names follow jlibtorrent 1.2.x. If you bump the version and a call stops
 * compiling, check that release's SessionManager / SettingsPack API.
 */
class TorrentEngine {
    data class Status(
        val name: String,
        val done: Long,
        val total: Long,
        val bytesPerSec: Long,
        val peers: Int,
        val finished: Boolean,
    )

    data class Meta(val name: String, val size: Long)

    companion object {
        /** Reads the name and size out of .torrent bytes. Throws if the data is not a torrent. */
        fun inspect(bytes: ByteArray): Meta {
            val info = TorrentInfo.bdecode(bytes)
            return Meta(info.name(), info.totalSize())
        }
    }

    private val session = SessionManager()
    private var started = false

    @Synchronized
    private fun ensureStarted() {
        if (started) return
        session.start()
        val sp = SettingsPack()
        sp.connectionsLimit(500)
        sp.downloadRateLimit(0)   // 0 = unlimited
        sp.activeDownloads(16)
        sp.activeLimit(32)
        session.applySettings(sp)
        started = true
    }

    /**
     * Downloads a magnet link, or a saved .torrent file when [source] is a file path.
     * Suspends until finished, reporting status about once a second.
     */
    suspend fun downloadTorrent(
        source: String,
        saveDir: File,
        onStatus: (Status) -> Unit,
    ) = withContext(Dispatchers.IO) {
        ensureStarted()
        saveDir.mkdirs()

        val info = if (source.startsWith("magnet:", ignoreCase = true)) {
            val data = session.fetchMagnet(source, 90, false)
                ?: throw IllegalStateException("No peers returned metadata for this magnet link")
            TorrentInfo.bdecode(data)
        } else {
            val f = File(source)
            if (!f.exists()) throw IllegalStateException("The saved .torrent file is missing")
            TorrentInfo.bdecode(f.readBytes())
        }
        session.download(info, saveDir)
        val handle = session.find(info.infoHash())
            ?: throw IllegalStateException("Torrent did not start")

        try {
            while (isActive) {
                val s = handle.status()
                val finished = s.isFinished
                onStatus(
                    Status(
                        name = info.name(),
                        done = s.totalWantedDone(),
                        total = s.totalWanted(),
                        bytesPerSec = s.downloadPayloadRate().toLong(),
                        peers = s.numPeers(),
                        finished = finished,
                    )
                )
                if (finished) break
                delay(1000)
            }
        } finally {
            if (!isActive) session.remove(handle) // cancelled: stop the torrent
        }
    }

    fun stop() {
        if (started) session.stop()
        started = false
    }
}
