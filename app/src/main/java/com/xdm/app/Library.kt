package com.xdm.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject

/** Bookmarks and browsing history, kept in app-private storage. Call [init] once at startup. */
object Library {
    data class Entry(val title: String, val url: String, val time: Long = 0L, val folder: String = "")

    private const val MAX_HISTORY = 500

    val bookmarks = mutableStateListOf<Entry>()
    val history = mutableStateListOf<Entry>()
    val shortcuts = mutableStateListOf<Entry>()

    private lateinit var prefs: SharedPreferences

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("comet_library", Context.MODE_PRIVATE)
        bookmarks.addAll(read("bookmarks"))
        history.addAll(read("history"))
        if (prefs.contains("shortcuts")) {
            shortcuts.addAll(read("shortcuts"))
            // One-time update of the default shortcuts: Gmail out, Internet Archive and MP4Moviez in.
            if (!prefs.getBoolean("shortcuts_v2", false)) {
                shortcuts.removeAll { hostOf(it.url) == "mail.google.com" }
                listOf(
                    Entry("Internet Archive", "https://archive.org/"),
                    Entry("MP4Moviez", "https://mp4moviez.in/"),
                ).forEach { d -> if (shortcuts.none { hostOf(it.url) == hostOf(d.url) }) shortcuts.add(d) }
                write("shortcuts", shortcuts)
                prefs.edit().putBoolean("shortcuts_v2", true).apply()
            }
        } else {
            shortcuts.addAll(
                listOf(
                    Entry("YouTube", "https://m.youtube.com/"),
                    Entry("Reddit", "https://www.reddit.com/"),
                    Entry("X", "https://x.com/"),
                    Entry("Internet Archive", "https://archive.org/"),
                    Entry("MP4Moviez", "https://mp4moviez.in/"),
                )
            )
            write("shortcuts", shortcuts)
            prefs.edit().putBoolean("shortcuts_v2", true).apply()
        }
    }

    private fun hostOf(url: String): String =
        try { android.net.Uri.parse(url).host.orEmpty().removePrefix("www.") } catch (_: Exception) { "" }

    fun isShortcut(url: String): Boolean {
        val h = hostOf(url)
        return h.isNotEmpty() && shortcuts.any { hostOf(it.url) == h }
    }

    /** Adds the site of [url] to the home screen, or removes it if it is already there. */
    fun toggleShortcut(title: String, url: String) {
        val h = hostOf(url)
        if (h.isEmpty()) return
        val i = shortcuts.indexOfFirst { hostOf(it.url) == h }
        if (i >= 0) {
            shortcuts.removeAt(i)
        } else {
            val scheme = try { android.net.Uri.parse(url).scheme ?: "https" } catch (_: Exception) { "https" }
            shortcuts.add(Entry(title.ifBlank { h }, "$scheme://$h/", System.currentTimeMillis()))
        }
        write("shortcuts", shortcuts)
    }

    fun isBookmarked(url: String) = bookmarks.any { it.url == url }

    fun toggleBookmark(title: String, url: String) {
        val i = bookmarks.indexOfFirst { it.url == url }
        if (i >= 0) bookmarks.removeAt(i) else bookmarks.add(0, Entry(title.ifBlank { url }, url, System.currentTimeMillis()))
        write("bookmarks", bookmarks)
    }

    fun moveBookmark(entry: Entry, folder: String) {
        val i = bookmarks.indexOf(entry)
        if (i < 0) return
        bookmarks[i] = entry.copy(folder = folder.trim())
        write("bookmarks", bookmarks)
    }

    fun removeBookmark(entry: Entry) {
        bookmarks.remove(entry)
        write("bookmarks", bookmarks)
    }

    /** Called for normal tabs only. Incognito tabs never reach this. */
    fun addHistory(title: String, url: String) {
        if (history.firstOrNull()?.url == url) return
        history.add(0, Entry(title.ifBlank { url }, url, System.currentTimeMillis()))
        while (history.size > MAX_HISTORY) history.removeAt(history.lastIndex)
        write("history", history)
    }

    fun removeHistory(entry: Entry) {
        history.remove(entry)
        write("history", history)
    }

    fun clearHistory() {
        history.clear()
        write("history", history)
    }

    private fun read(key: String): List<Entry> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                Entry(o.getString("title"), o.getString("url"), o.optLong("time"), o.optString("folder"))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun write(key: String, list: List<Entry>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("title", it.title).put("url", it.url).put("time", it.time).put("folder", it.folder))
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }
}
