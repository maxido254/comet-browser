package com.xdm.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject

/** Bookmarks and browsing history, kept in app-private storage. Call [init] once at startup. */
object Library {
    data class Entry(val title: String, val url: String, val time: Long = 0L)

    private const val MAX_HISTORY = 500

    val bookmarks = mutableStateListOf<Entry>()
    val history = mutableStateListOf<Entry>()

    private lateinit var prefs: SharedPreferences

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("comet_library", Context.MODE_PRIVATE)
        bookmarks.addAll(read("bookmarks"))
        history.addAll(read("history"))
    }

    fun isBookmarked(url: String) = bookmarks.any { it.url == url }

    fun toggleBookmark(title: String, url: String) {
        val i = bookmarks.indexOfFirst { it.url == url }
        if (i >= 0) bookmarks.removeAt(i) else bookmarks.add(0, Entry(title.ifBlank { url }, url, System.currentTimeMillis()))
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
                Entry(o.getString("title"), o.getString("url"), o.optLong("time"))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun write(key: String, list: List<Entry>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("title", it.title).put("url", it.url).put("time", it.time))
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }
}
