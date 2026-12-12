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
        "adaway" to "https://adaway.org/hosts.txt",
        "hagezi" to "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/hosts/pro.txt",
    )

    @Volatile private var blocked: Set<String> = builtin
    @Volatile private var allowedByLists: Set<String> = emptySet()
    @Volatile var count = builtin.size
    @Volatile var status = ""
    @Volatile var updating = false

    @Volatile private var loaded = false

    private fun dir(ctx: Context) = File(ctx.filesDir, "lists").apply { mkdirs() }

    /** Reads the downloaded lists. Slow (hundreds of thousands of lines): never call from the main thread. */
    @Synchronized fun load(ctx: Context) {
        val b = HashSet<String>(builtin)
        val a = HashSet<String>()
        dir(ctx).listFiles { f -> f.name.endsWith(".txt") }?.forEach { f ->
            try { f.useLines { seq -> seq.forEach { parse(it, b, a) } } } catch (_: Exception) { }
        }
        blocked = b; allowedByLists = a; count = b.size; loaded = true
    }

    fun ensureLoaded(ctx: Context) { if (!loaded) load(ctx) }

    private fun validHost(h: String): Boolean {
        if (h.length < 3 || h.length > 253 || !h.contains('.')) return false
        for (c in h) if (!(c in 'a'..'z' || c in '0'..'9' || c == '.' || c == '-' || c == '_')) return false
        return h[0] != '.' && h[0] != '-' && !h.all { it.isDigit() || it == '.' }
    }

    private fun parse(raw: String, b: MutableSet<String>, a: MutableSet<String>) {
        val line = raw.trim().lowercase()
        if (line.isEmpty()) return
        val c0 = line[0]
        if (c0 == '#' || c0 == '!') return
        if (c0 == '0' || c0 == '1') { // hosts format: "0.0.0.0 host"
            val sp = line.indexOfFirst { it == ' ' || it == '\t' }
            if (sp > 0) {
                val ip = line.substring(0, sp)
                if (ip == "0.0.0.0" || ip == "127.0.0.1") {
                    val rest = line.substring(sp).trim()
                    val h = rest.takeWhile { it != ' ' && it != '\t' && it != '#' }
                    if (validHost(h)) b.add(h)
                }
            }
            return
        }
        if (line.endsWith("^")) { // AdGuard style: ||host^ and @@||host^
            if (line.startsWith("@@||")) { val h = line.substring(4, line.length - 1); if (validHost(h)) a.add(h) }
            else if (line.startsWith("||")) { val h = line.substring(2, line.length - 1); if (validHost(h)) b.add(h) }
        }
    }

    /** True when [name] (or a parent name) is on a list and the person has not allowed it. */
    fun isBlocked(name: String): Boolean {
        if (name.isEmpty()) return false
        val mine = Prefs.custom
        var q = name
        while (q.contains('.')) { if (q in mine) return true; q = q.substringAfter('.') }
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
