package com.xdm.app

import android.util.Xml
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Top stories on the home screen, read from public BBC News RSS feeds. No account or key needed. */
object News {
    data class Feed(val key: String, val label: String, val url: String)

    data class Story(
        val title: String,
        val link: String,
        val source: String,
        val published: Long,
        val images: List<String>,
    )

    val feeds = listOf(
        Feed("top", "Top", "https://feeds.bbci.co.uk/news/rss.xml"),
        Feed("world", "World", "https://feeds.bbci.co.uk/news/world/rss.xml"),
        Feed("africa", "Africa", "https://feeds.bbci.co.uk/news/world/africa/rss.xml"),
        Feed("business", "Business", "https://feeds.bbci.co.uk/news/business/rss.xml"),
        Feed("tech", "Tech", "https://feeds.bbci.co.uk/news/technology/rss.xml"),
        Feed("sport", "Sport", "https://feeds.bbci.co.uk/sport/rss.xml"),
    )

    var stories by mutableStateOf<List<Story>>(emptyList())
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val cache = mutableMapOf<String, Pair<Long, List<Story>>>()
    private var current = ""

    fun load(key: String, force: Boolean = false) {
        val feed = feeds.firstOrNull { it.key == key } ?: feeds.first()
        current = feed.key
        val hit = cache[feed.key]
        if (!force && hit != null && System.currentTimeMillis() - hit.first < 10 * 60 * 1000L) {
            stories = hit.second
            failed = false
            loading = false
            return
        }
        loading = true
        failed = false
        scope.launch {
            try {
                val list = withContext(Dispatchers.IO) { fetch(feed) }
                cache[feed.key] = System.currentTimeMillis() to list
                if (current == feed.key) {
                    stories = list
                    failed = list.isEmpty()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (current == feed.key) failed = true
            } finally {
                if (current == feed.key) loading = false
            }
        }
    }

    private fun fetch(feed: Feed): List<Story> {
        val req = Request.Builder().url(feed.url).header("User-Agent", "Comet/1.0").build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return parse(r.body!!.byteStream(), "BBC News").take(25)
        }
    }

    private fun parse(input: InputStream, source: String): List<Story> {
        val p = Xml.newPullParser()
        p.setInput(input, null)
        val out = ArrayList<Story>()
        var inItem = false
        var title = ""
        var link = ""
        var date = 0L
        val imgs = ArrayList<Pair<Int, String>>()
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "item" -> { inItem = true; title = ""; link = ""; date = 0L; imgs.clear() }
                    "title" -> if (inItem) title = p.nextText().trim()
                    "link" -> if (inItem) link = p.nextText().trim()
                    "pubDate" -> if (inItem) date = parseDate(p.nextText())
                    "media:thumbnail" -> if (inItem) {
                        val u = p.getAttributeValue(null, "url")
                        val w = p.getAttributeValue(null, "width")?.toIntOrNull() ?: 0
                        if (!u.isNullOrBlank()) imgs.add(w to u)
                    }
                }
            } else if (ev == XmlPullParser.END_TAG && p.name == "item") {
                inItem = false
                if (title.isNotEmpty() && link.startsWith("http")) {
                    val best = imgs.maxByOrNull { it.first }?.second
                    val pics = when {
                        best == null -> emptyList()
                        best.contains("/240/") -> listOf(best.replace("/240/", "/480/"), best)
                        else -> listOf(best)
                    }
                    out.add(Story(title, link, source, date, pics))
                }
            }
            ev = p.next()
        }
        return out
    }

    private fun parseDate(s: String): Long = try {
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(s.trim())?.time ?: 0L
    } catch (_: Exception) {
        0L
    }

    fun timeAgo(ms: Long): String {
        if (ms <= 0) return ""
        val minutes = (System.currentTimeMillis() - ms) / 60000L
        return when {
            minutes < 1 -> "Just now"
            minutes < 60 -> "${minutes}m ago"
            minutes < 60 * 24 -> "${minutes / 60}h ago"
            else -> "${minutes / (60 * 24)}d ago"
        }
    }
}
