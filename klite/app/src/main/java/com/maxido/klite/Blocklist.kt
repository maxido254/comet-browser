package com.maxido.klite

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** The set of ad, tracker and malware names to refuse, built from public lists the app downloads. */
object Blocklist {
    private val builtin = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com", "2mdn.net",
        "adnxs.com", "taboola.com", "outbrain.com", "criteo.com", "criteo.net", "scorecardresearch.com", "hotjar.com",
        "popads.net", "propellerads.com", "adsterra.com", "exoclick.com", "mgid.com", "pubmatic.com", "rubiconproject.com",
        "openx.net", "amazon-adsystem.com", "moatads.com", "adform.net", "smartadserver.com", "advertising.com",
        "yieldmo.com", "revcontent.com", "zedo.com", "juicyads.com", "trafficjunky.net", "adcash.com", "hilltopads.net",
        "adsafeprotected.com", "serving-sys.com", "casalemedia.com", "bidswitch.net", "3lift.com", "sharethrough.com",
        "indexww.com", "tapad.com", "bluekai.com", "krxd.net", "demdex.net", "quantserve.com", "teads.tv", "smaato.net",
        "inmobi.com", "unityads.unity3d.com", "applovin.com", "ads.yahoo.com", "adskeeper.com", "clickadu.com",
        "monetag.com", "a-ads.com", "bidvertiser.com", "app-measurement.com", "ads.mopub.com", "supersonicads.com",
        "ironsrc.com", "vungle.com", "chartboost.com", "adcolony.com", "startappservice.com", "flurry.com",
    )

    private val lists = listOf(
        "peterlowe" to "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
        "stevenblack" to "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
        "adguard" to "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt",
        "hagezi" to "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/hosts/pro.txt",
    )

    @Volatile private var blocked: Set<String> = builtin
    @Volatile private var allowedByLists: Set<String> = emptySet()
    @Volatile var count = builtin.size
    @Volatile var status = ""
    @Volatile var updating = false

    private val hostsLine = Regex("""^(?:0\.0\.0\.0|127\.0\.0\.1)\s+([a-z0-9][a-z0-9._-]*\.[a-z0-9-]+)""")
    private val adguardRule = Regex("""^\|\|([a-z0-9][a-z0-9._-]*\.[a-z0-9-]+)\^$""")
    private val adguardAllow = Regex("""^@@\|\|([a-z0-9][a-z0-9._-]*\.[a-z0-9-]+)\^$""")

    private fun dir(ctx: Context) = File(ctx.filesDir, "lists").apply { mkdirs() }

    fun load(ctx: Context) {
        val b = HashSet<String>(builtin)
        val a = HashSet<String>()
        dir(ctx).listFiles { f -> f.name.endsWith(".txt") }?.forEach { f ->
            try { f.useLines { seq -> seq.forEach { parse(it, b, a) } } } catch (_: Exception) { }
        }
        blocked = b; allowedByLists = a; count = b.size
    }

    private fun parse(raw: String, b: MutableSet<String>, a: MutableSet<String>) {
        val line = raw.trim().lowercase()
        if (line.isEmpty() || line[0] == '#' || line[0] == '!') return
        hostsLine.find(line)?.let { b.add(it.groupValues[1]); return }
        adguardAllow.matchEntire(line)?.let { a.add(it.groupValues[1]); return }
        adguardRule.matchEntire(line)?.let { if (!it.groupValues[1].all { c -> c.isDigit() || c == '.' }) b.add(it.groupValues[1]) }
    }

    /** True when [name] (or a parent name) is on a list and the person has not allowed it. */
    fun isBlocked(name: String): Boolean {
        if (name.isEmpty()) return false
        val allow = Prefs.allowed
        var p = name
        while (p.contains('.')) {
            if (p in allow || p in allowedByLists) return false
            p = p.substringAfter('.')
        }
        p = name
        while (p.contains('.')) {
            if (p in blocked) return true
            p = p.substringAfter('.')
        }
        return false
    }

    fun update(ctx: Context) {
        if (updating) return
        updating = true
        status = "Updating…"
        var ok = 0
        val failed = ArrayList<String>()
        for ((name, url) in lists) {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 60000
                if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
                val tmp = File(dir(ctx), "$name.tmp")
                c.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                if (tmp.length() < 1000) throw java.io.IOException("empty")
                tmp.copyTo(File(dir(ctx), "$name.txt"), overwrite = true); tmp.delete()
                ok++
            } catch (_: Exception) { failed.add(name) }
        }
        load(ctx)
        if (ok > 0) Prefs.listsUpdated = System.currentTimeMillis()
        status = when {
            failed.isEmpty() -> "Updated $ok lists"
            ok == 0 -> "Could not download the lists. Check your connection."
            else -> "Updated $ok lists. Failed: ${failed.joinToString()}"
        }
        updating = false
    }
}
