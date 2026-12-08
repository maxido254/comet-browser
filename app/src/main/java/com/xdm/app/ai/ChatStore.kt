package com.xdm.app.ai

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject

/** Saved Comet AI chats, kept on the phone only (text, not photos). */
object ChatStore {
    class Saved(val id: String, val title: String, val updated: Long, val msgs: List<Pair<String, String>>)

    val chats = mutableStateListOf<Saved>()
    private var prefs: android.content.SharedPreferences? = null

    fun init(ctx: Context) {
        if (prefs != null) return
        prefs = ctx.applicationContext.getSharedPreferences("comet_ai_chats", Context.MODE_PRIVATE)
        try {
            val arr = JSONArray(prefs!!.getString("chats", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val m = o.getJSONArray("m")
                chats.add(
                    Saved(
                        o.getString("id"), o.getString("t"), o.getLong("u"),
                        (0 until m.length()).map { k -> m.getJSONObject(k).let { it.getString("r") to it.getString("x") } },
                    )
                )
            }
        } catch (_: Exception) { }
    }

    fun save(id: String, msgs: List<AiMsg>) {
        val text = msgs.filter { !it.isError && it.text.isNotBlank() }.map { it.role to it.text.take(6000) }
        if (text.isEmpty()) return
        val title = (text.firstOrNull { it.first == "user" }?.second ?: "Chat").replace('\n', ' ').take(40)
        chats.removeAll { it.id == id }
        chats.add(0, Saved(id, title, System.currentTimeMillis(), text))
        while (chats.size > 40) chats.removeAt(chats.lastIndex)
        persist()
    }

    fun delete(id: String) { chats.removeAll { it.id == id }; persist() }

    fun clear() { chats.clear(); persist() }

    private fun persist() {
        val arr = JSONArray()
        chats.forEach { c ->
            arr.put(
                JSONObject().put("id", c.id).put("t", c.title).put("u", c.updated).put(
                    "m", JSONArray().apply { c.msgs.forEach { put(JSONObject().put("r", it.first).put("x", it.second)) } }
                )
            )
        }
        prefs?.edit()?.putString("chats", arr.toString())?.apply()
    }
}
