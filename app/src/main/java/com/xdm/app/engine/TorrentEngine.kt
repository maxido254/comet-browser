package com.xdm.app.engine

import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.SettingsPack
import com.frostwire.jlibtorrent.TorrentInfo
import kotlinx.coroutines.*
import java.io.File

/**
 * Torrent downloads on top of libtorrent (jlibtorrent).
 *
 * Tuned for throughput: many peer connections, no rate cap, several active torrents.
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

    private val session = SessionManager()
    private var started = false

    @Synchronized
    private fun ensureStarted() {
        if (started) return
        session.start()
        val sp = SettingsPack()
        sp.connectionsLimit(500)
        sp.downloadRateLimit(0)   // 0 = unlimited
        sp.activeDownloads(8)
        sp.activeLimit(16)
        session.applySettings(sp)
        started = true
    }

    /** Downloads a magnet link. Suspends until finished, reporting status about once a second. */
    suspend fun downloadMagnet(
        magnet: String,
        saveDir: File,
        onStatus: (Status) -> Unit,
    ) = withContext(Dispatchers.IO) {
        ensureStarted()
        saveDir.mkdirs()

        val data = session.fetchMagnet(magnet, 90, saveDir)
            ?: throw IllegalStateException("No peers returned metadata for this magnet link")
        val info = TorrentInfo.bdecode(data)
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
