package com.xdm.app.engine

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Saves streamed videos (HLS playlists, ".m3u8") as one file: it fetches the small pieces in order,
 * decrypts them when the stream uses plain AES-128, and joins them. Pieces in the TS format are then
 * repacked into an MP4 by the phone's own media tools; if that fails the joined .ts file is kept.
 * Live streams and copy-protected streams (DRM) are refused.
 */
class HlsDownloader {
    class Variant(val url: String, val bandwidth: Long, val height: Int)
    class Seg(val url: String, val seq: Long, val keyUri: String?, val iv: ByteArray?)
    class Media(val segs: List<Seg>, val initUrl: String?, val live: Boolean)

    private val client = OkHttpClient.Builder()
        .addNetworkInterceptor(SecureHttp.guard)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun get(url: String, headers: Map<String, String>): ByteArray {
        val req = SecureHttp.request(url, headers).build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return r.body!!.bytes()
        }
    }

    private fun resolve(base: String, ref: String): String =
        try { URI(base).resolve(ref.trim()).toString() } catch (_: Exception) { ref.trim() }

    private fun attrs(line: String): Map<String, String> {
        val out = HashMap<String, String>()
        Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)").findAll(line.substringAfter(':')).forEach {
            out[it.groupValues[1]] = it.groupValues[2].trim('"')
        }
        return out
    }

    fun parseMaster(text: String, base: String): List<Variant> {
        val out = ArrayList<Variant>()
        val lines = text.lines().map { it.trim() }
        for (i in lines.indices) {
            if (!lines[i].startsWith("#EXT-X-STREAM-INF")) continue
            val a = attrs(lines[i])
            val uri = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: continue
            val h = a["RESOLUTION"]?.substringAfter('x')?.toIntOrNull() ?: 0
            out.add(Variant(resolve(base, uri), a["BANDWIDTH"]?.toLongOrNull() ?: 0, h))
        }
        return out.sortedWith(compareByDescending<Variant> { it.height }.thenByDescending { it.bandwidth })
    }

    private fun hexIv(s: String): ByteArray {
        val h = s.removePrefix("0x").removePrefix("0X").padStart(32, '0')
        return ByteArray(16) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun parseMedia(text: String, base: String): Media {
        val segs = ArrayList<Seg>()
        var seq = 0L
        var key: String? = null
        var iv: ByteArray? = null
        var init: String? = null
        for (raw in text.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> seq = line.substringAfter(':').trim().toLongOrNull() ?: 0
                line.startsWith("#EXT-X-KEY:") -> {
                    val a = attrs(line)
                    when (a["METHOD"]) {
                        "NONE" -> { key = null; iv = null }
                        "AES-128" -> {
                            key = resolve(base, a["URI"] ?: throw IOException("Missing key"))
                            iv = a["IV"]?.let { hexIv(it) }
                        }
                        else -> throw IOException("This video is copy-protected and can't be saved.")
                    }
                }
                line.startsWith("#EXT-X-MAP:") -> init = attrs(line)["URI"]?.let { resolve(base, it) }
                line.isNotEmpty() && !line.startsWith("#") -> { segs.add(Seg(resolve(base, line), seq, key, iv)); seq++ }
            }
        }
        return Media(segs, init, !text.contains("#EXT-X-ENDLIST"))
    }

    /** What can be saved from a playlist link: pairs of (quality label, playlist link). Empty if nothing can. */
    fun probe(url: String, headers: Map<String, String>): List<Pair<String, String>> = try {
        val text = String(get(url, headers))
        if (!text.startsWith("#EXTM3U")) emptyList()
        else if (text.contains("#EXT-X-STREAM-INF")) {
            parseMaster(text, url).map { v ->
                (if (v.height > 0) "${v.height}p" else if (v.bandwidth > 0) "${v.bandwidth / 1000} kbps" else "") to v.url
            }.distinctBy { it.second }
        } else if (parseMedia(text, url).let { it.live || it.segs.isEmpty() }) emptyList()
        else listOf("" to url)
    } catch (_: Exception) {
        emptyList()
    }

    private fun fetchSeg(s: Seg, headers: Map<String, String>, keys: ConcurrentHashMap<String, ByteArray>): ByteArray {
        val data = get(s.url, headers)
        val k = s.keyUri ?: return data
        val key = keys.getOrPut(k) { get(k, headers) }
        if (key.size != 16) throw IOException("Unsupported key")
        val ivBytes = s.iv ?: ByteArray(16).also { b ->
            var v = s.seq
            for (i in 15 downTo 8) { b[i] = (v and 0xff).toByte(); v = v shr 8 }
        }
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ivBytes))
        return c.doFinal(data)
    }

    /** Returns the final file name (it becomes ".ts" if the MP4 repack was not possible). */
    suspend fun download(
        source: String, headers: Map<String, String>, dir: File, name: String,
        progress: (done: Long, total: Long, bytesPerSec: Long) -> Unit,
    ): String {
        var base = source
        var text = String(get(source, headers))
        if (!text.startsWith("#EXTM3U")) throw IOException("This is not a video playlist.")
        if (text.contains("#EXT-X-STREAM-INF")) {
            val v = parseMaster(text, source).firstOrNull() ?: throw IOException("No video found in the playlist.")
            base = v.url
            text = String(get(v.url, headers))
        }
        val media = parseMedia(text, base)
        if (media.live) throw IOException("Live streams can't be saved.")
        if (media.segs.isEmpty()) throw IOException("The playlist is empty.")

        val part = File(dir, "$name.part")
        part.delete()
        val keys = ConcurrentHashMap<String, ByteArray>()
        var bytes = 0L
        val t0 = System.currentTimeMillis()
        part.outputStream().buffered(256 * 1024).use { out ->
            media.initUrl?.let { out.write(get(it, headers)) }
            var i = 0
            while (i < media.segs.size) {
                val chunk = media.segs.subList(i, minOf(i + 6, media.segs.size))
                val parts = coroutineScope {
                    chunk.map { s -> async(Dispatchers.IO) { fetchSeg(s, headers, keys) } }.awaitAll()
                }
                for (p in parts) { out.write(p); bytes += p.size }
                i += chunk.size
                val elapsed = maxOf(1L, System.currentTimeMillis() - t0)
                progress(bytes, bytes * media.segs.size / i, bytes * 1000 / elapsed)
                coroutineScope { ensureActive() }
            }
        }

        val target = File(dir, name)
        if (media.initUrl != null || !name.endsWith(".mp4", true)) {
            target.delete(); part.renameTo(target); return name
        }
        target.delete()
        if (remux(part, target)) { part.delete(); return name }
        target.delete()
        val tsName = name.removeSuffix(".mp4").removeSuffix(".MP4") + ".ts"
        File(dir, tsName).delete()
        part.renameTo(File(dir, tsName))
        return tsName
    }

    private fun remux(src: File, dst: File): Boolean {
        val ex = MediaExtractor()
        var mux: MediaMuxer? = null
        return try {
            ex.setDataSource(src.absolutePath)
            mux = MediaMuxer(dst.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val map = HashMap<Int, Int>()
            for (t in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(t)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("video/") || m.startsWith("audio/")) { map[t] = mux.addTrack(f); ex.selectTrack(t) }
            }
            if (map.isEmpty()) return false
            mux.start()
            val buf = ByteBuffer.allocate(8 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val size = ex.readSampleData(buf, 0)
                if (size < 0) break
                info.set(0, size, ex.sampleTime, ex.sampleFlags)
                mux.writeSampleData(map[ex.sampleTrackIndex] ?: break, buf, info)
                ex.advance()
            }
            mux.stop()
            true
        } catch (_: Exception) {
            false
        } finally {
            try { ex.release() } catch (_: Exception) { }
            try { mux?.release() } catch (_: Exception) { }
        }
    }
}
