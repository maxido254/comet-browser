package com.xdm.app.browser

import com.xdm.app.engine.FileTypes
import com.xdm.app.engine.SecureHttp
import okhttp3.OkHttpClient
import org.json.JSONArray
import java.net.URLDecoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** One video or audio file found on a page. */
class VideoItem(
    val url: String,
    val label: String,
    val ext: String,
    /** True for a streamed video (HLS playlist); it is joined into one file when downloaded. */
    val hls: Boolean = false,
) {
    /** Size in bytes once the server has told us; -1 until then, 0 if it won't say. */
    @Volatile var size: Long = -1
}

/**
 * Finds videos on a page without any bridge between the page and the app (a bridge is a way in for
 * malicious pages). Two sources are used: the addresses the page loads, which the browser reports,
 * and a read-only scan of the page's own <video>, <audio> and <source> tags.
 *
 * Plain files are listed directly. Streamed videos (HLS ".m3u8") are looked at by the tab, which lists each
 * quality it offers; live and copy-protected streams are left out.
 */
object VideoSniffer {
    private val mediaExt = setOf("mp4", "m4v", "webm", "mkv", "mov", "3gp", "flv", "avi", "mp3", "m4a", "ogg", "opus", "wav", "aac")

    /** The script that gathers candidate addresses. It only reads the page; it changes nothing. */
    const val SCAN_JS = """(function(){try{
var out=[];function add(u){if(u&&typeof u==='string'&&/^https?:/i.test(u))out.push(u);}
document.querySelectorAll('video,audio').forEach(function(v){add(v.currentSrc);add(v.src);});
document.querySelectorAll('video source[src],audio source[src]').forEach(function(s){add(s.src);});
document.querySelectorAll('meta[property="og:video"],meta[property="og:video:url"],meta[property="og:video:secure_url"],meta[property="og:audio"]').forEach(function(m){add(m.content);});
try{performance.getEntriesByType('resource').slice(-300).forEach(function(e){add(e.name);});}catch(e){}
return JSON.stringify(out.slice(0,200));}catch(e){return '[]';}})()"""

    fun isHls(url: String): Boolean =
        url.startsWith("http", ignoreCase = true) && url.substringBefore('?').substringBefore('#').lowercase().endsWith(".m3u8")

    /** Does this address look like a downloadable media file? */
    fun looksLikeMedia(url: String): Boolean {
        if (!url.startsWith("http", ignoreCase = true)) return false
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        val e = FileTypes.extOf(path)
        if (e in mediaExt) return true
        val q = url.substringAfter('?', "").lowercase()
        if ("mime=video" in q || "mime=audio" in q || "mime%3dvideo" in q) return true
        return false
    }

    fun parse(json: String?): List<String> = try {
        val arr = JSONArray(json ?: "[]")
        (0 until arr.length()).map { arr.getString(it) }
    } catch (_: Exception) {
        emptyList()
    }

    fun labelFor(url: String, pageTitle: String): String {
        val raw = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        val decoded = try { URLDecoder.decode(raw, "UTF-8") } catch (_: Exception) { raw }
        val clean = FileTypes.sanitize(decoded)
        val e = FileTypes.extOf(clean)
        return if (clean.isNotEmpty() && clean.length <= 48 && e.isNotEmpty() && clean.lowercase().removeSuffix(".$e") !in setOf("videoplayback", "video", "index", "stream")) {
            clean
        } else {
            pageTitle.take(48).ifBlank { "Video" } + (if (e.isNotEmpty()) ".$e" else "")
        }
    }

    // ---- size lookup (one at a time, so the page is never slowed down) ----

    private val sizeClient = OkHttpClient.Builder()
        .addNetworkInterceptor(SecureHttp.guard)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
    private val sizeQueue = Executors.newSingleThreadExecutor { r -> Thread(r, "comet-video-size").apply { isDaemon = true } }

    fun lookupSize(item: VideoItem, headers: Map<String, String>, done: () -> Unit) {
        sizeQueue.execute {
            try {
                val req = SecureHttp.request(item.url, headers).header("Range", "bytes=0-0").build()
                sizeClient.newCall(req).execute().use { r ->
                    val total = when {
                        r.code == 206 -> r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: 0L
                        r.isSuccessful -> r.header("Content-Length")?.toLongOrNull() ?: 0L
                        else -> 0L
                    }
                    item.size = total
                }
            } catch (_: Exception) {
                item.size = 0
            }
            done()
        }
    }
}
