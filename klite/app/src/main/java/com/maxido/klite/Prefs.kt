package com.maxido.klite

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private lateinit var p: SharedPreferences
    fun init(ctx: Context) { if (!::p.isInitialized) p = ctx.applicationContext.getSharedPreferences("klite", Context.MODE_PRIVATE) }

    var on: Boolean
        get() = p.getBoolean("on", false)
        set(v) { p.edit().putBoolean("on", v).apply() }

    /** Apps K-Lite leaves alone (their lookups are not filtered). */
    var excluded: Set<String>
        get() = p.getStringSet("excluded", emptySet()) ?: emptySet()
        set(v) { p.edit().putStringSet("excluded", v).apply() }

    /** Websites the person wants to work even though a list blocks them. */
    var allowed: Set<String>
        get() = p.getStringSet("allowed", emptySet()) ?: emptySet()
        set(v) { p.edit().putStringSet("allowed", v).apply() }

    /** Names the person chose to block themselves; these win over every list. */
    var custom: Set<String>
        get() = p.getStringSet("custom", emptySet()) ?: emptySet()
        set(v) { p.edit().putStringSet("custom", v).apply() }

    var upstream: String
        get() = p.getString("upstream", "94.140.14.14") ?: "94.140.14.14"
        set(v) { p.edit().putString("upstream", v).apply() }

    var blockedTotal: Long
        get() = p.getLong("blockedTotal", 0)
        set(v) { p.edit().putLong("blockedTotal", v).apply() }

    var listsUpdated: Long
        get() = p.getLong("listsUpdated", 0)
        set(v) { p.edit().putLong("listsUpdated", v).apply() }
}

object Stats {
    class Entry(val name: String, val time: Long, val app: String, val blocked: Boolean)

    @Volatile var total = 0L
    @Volatile var blocked = 0L
    private val recent = ArrayDeque<Entry>()

    @Synchronized fun record(name: String, wasBlocked: Boolean, app: String = "") {
        total++
        if (wasBlocked) blocked++
        // Keep the latest lookup of each name once, so the list shows what apps really ask for.
        val it = recent.iterator()
        while (it.hasNext()) { val e = it.next(); if (e.name == name && e.app == app) { it.remove(); break } }
        recent.addFirst(Entry(name, System.currentTimeMillis(), app, wasBlocked))
        while (recent.size > 400) recent.removeLast()
    }

    @Synchronized fun recentList(): List<Entry> = recent.toList()
    @Synchronized fun clear() { recent.clear(); total = 0; blocked = 0 }
}
