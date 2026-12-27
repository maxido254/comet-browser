package com.xdm.app.browser

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/** What each site is allowed to use (camera, microphone, location). Remembered like Chrome does. */
object SitePerms {
    enum class Kind(val noun: String) { CAMERA("camera"), MIC("microphone"), LOCATION("location") }

    class Entry(val origin: String, val kind: Kind, val allowed: Boolean)

    /** Bumped on every change so lists on screen refresh. */
    var version by mutableIntStateOf(0)
        private set

    private lateinit var prefs: SharedPreferences

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("comet_site_permissions", Context.MODE_PRIVATE)
    }

    private fun key(origin: String, kind: Kind) = "$origin|${kind.name}"

    /** True = allowed before, false = blocked before, null = not decided yet (ask). */
    fun get(origin: String, kind: Kind): Boolean? {
        if (!::prefs.isInitialized || !prefs.contains(key(origin, kind))) return null
        return prefs.getBoolean(key(origin, kind), false)
    }

    fun set(origin: String, kind: Kind, allowed: Boolean) {
        if (!::prefs.isInitialized) return
        prefs.edit().putBoolean(key(origin, kind), allowed).apply()
        version++
    }

    fun forget(origin: String, kind: Kind) {
        if (!::prefs.isInitialized) return
        prefs.edit().remove(key(origin, kind)).apply()
        version++
    }

    fun all(): List<Entry> {
        if (!::prefs.isInitialized) return emptyList()
        @Suppress("UNUSED_EXPRESSION") version
        return prefs.all.mapNotNull { (k, v) ->
            val origin = k.substringBeforeLast('|', "")
            val kind = Kind.values().firstOrNull { it.name == k.substringAfterLast('|') } ?: return@mapNotNull null
            if (origin.isEmpty() || v !is Boolean) null else Entry(origin, kind, v)
        }.sortedWith(compareBy({ it.origin }, { it.kind.ordinal }))
    }

    fun clear() {
        if (!::prefs.isInitialized) return
        prefs.edit().clear().apply()
        version++
    }
}
