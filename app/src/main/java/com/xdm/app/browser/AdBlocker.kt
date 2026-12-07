package com.xdm.app.browser

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xdm.app.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Ad and tracker blocker.
 *
 * Three layers:
 *  1. Network blocking. Requests to listed ad, tracker and malware hosts never leave the phone.
 *     Starts with a built-in list, then loads real filter lists (EasyList, EasyPrivacy, Peter Lowe's
 *     list, AdGuard DNS filter) that the app downloads and refreshes by itself.
 *  2. Page cleanup. Generic "hide this element" rules from those lists collapse the empty boxes
 *     and banners that remain after their requests are blocked.
 *  3. Per-site switch. Turn blocking off for one site that breaks.
 *
 * Honest limits: WebView hands us each request's address but not what kind of file it is, so Comet
 * understands domain rules and generic hiding rules, not the full filter language. Ads served from
 * the same address as the content (some video sites) cannot be told apart and are not blocked.
 */
object AdBlocker {
    @Volatile var enabled = true
    @Volatile var cosmetic = true

    private class Rules(
        val blockAll: Set<String>,
        val blockThird: Set<String>,
        val allow: Set<String>,
        val script: String,
    )

    private val builtin = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "google-analytics.com", "2mdn.net", "adnxs.com", "taboola.com", "outbrain.com",
        "criteo.com", "criteo.net", "scorecardresearch.com", "hotjar.com", "popads.net",
        "propellerads.com", "adsterra.com", "exoclick.com", "mgid.com", "pubmatic.com",
        "rubiconproject.com", "openx.net", "amazon-adsystem.com", "moatads.com", "adform.net",
        "smartadserver.com", "advertising.com", "yieldmo.com", "revcontent.com", "zedo.com",
        "juicyads.com", "trafficjunky.net", "onclickads.net", "adcash.com", "hilltopads.net",
        "adsafeprotected.com", "serving-sys.com", "casalemedia.com", "bidswitch.net", "3lift.com",
        "sharethrough.com", "indexww.com", "tapad.com", "bluekai.com", "krxd.net", "demdex.net",
        "quantserve.com", "quantcount.com", "adition.com", "teads.tv", "smaato.net", "inmobi.com",
        "unityads.unity3d.com", "applovin.com", "ads.yahoo.com", "pagead2.googlesyndication.com",
        "ad.doubleclick.net", "stats.g.doubleclick.net", "adskeeper.com",
        "clickadu.com", "richpush.co", "pushame.com", "monetag.com", "a-ads.com", "bidvertiser.com",
    )

    @Volatile private var rules = Rules(builtin, emptySet(), emptySet(), "")

    /** Sites where blocking is switched off. Compose-visible; [siteAllowSnap] is the thread-safe copy. */
    val siteAllow = mutableStateListOf<String>()
    @Volatile private var siteAllowSnap: Set<String> = emptySet()

    var ruleCount by mutableIntStateOf(builtin.size)
    var updating by mutableStateOf(false)
    var status by mutableStateOf("")
    var lastUpdated by mutableLongStateOf(0L)

    private val lists = listOf(
        "easylist" to "https://easylist.to/easylist/easylist.txt",
        "easyprivacy" to "https://easylist.to/easylist/easyprivacy.txt",
        "peterlowe" to "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
        "adguard-dns" to "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt",
    )

    private val domainRule = Regex("""^\|\|([a-z0-9][a-z0-9.-]*\.[a-z0-9-]+)\^(?:\$(.+))?$""")
    private val hostsLine = Regex("""^(?:0\.0\.0\.0|127\.0\.0\.1)\s+([a-z0-9][a-z0-9.-]*\.[a-z0-9-]+)""")
    private val badSelector = listOf(":has", ":-abp", ":xpath", ":matches", "+js(", ":style", ":remove", ":upward", ":contains", "{", "}", "\\")
    private val secondLevel = setOf("co", "com", "org", "net", "gov", "edu", "ac")
    private const val MAX_COSMETIC = 2500

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private lateinit var prefs: SharedPreferences
    private lateinit var dir: File

    /** Call once at startup. Loads saved lists in the background and refreshes them when stale. */
    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("comet_adblock", Context.MODE_PRIVATE)
        dir = File(ctx.applicationContext.filesDir, "filters")
        siteAllow.addAll(prefs.getStringSet("allow", emptySet()) ?: emptySet())
        siteAllowSnap = siteAllow.toSet()
        lastUpdated = prefs.getLong("updated", 0L)
        scope.launch {
            reload()
            val stale = System.currentTimeMillis() - lastUpdated > 3L * 24 * 3600 * 1000
            if (Settings.autoUpdateLists && stale) runUpdate()
        }
    }

    // ---- per-site switch ---------------------------------------------------------------

    fun isAllowed(pageHost: String?): Boolean {
        if (pageHost == null) return false
        val h = pageHost.lowercase()
        return siteAllowSnap.any { h == it || h.endsWith(".$it") }
    }

    fun toggleSite(pageHost: String?) {
        if (pageHost == null) return
        val h = pageHost.lowercase().removePrefix("www.")
        if (!siteAllow.remove(h)) siteAllow.add(h)
        siteAllowSnap = siteAllow.toSet()
        prefs.edit().putStringSet("allow", siteAllowSnap).apply()
    }

    // ---- blocking ----------------------------------------------------------------------

    fun shouldBlock(host: String?, pageHost: String?): Boolean {
        if (!enabled || host == null) return false
        if (isAllowed(pageHost)) return false
        val r = rules
        val h = host.lowercase()

        var p = h
        while (p.contains('.')) {
            if (p in r.allow) return false
            p = p.substringAfter('.')
        }
        p = h
        while (p.contains('.')) {
            if (p in r.blockAll) return true
            if (p in r.blockThird && isThirdParty(h, pageHost)) return true
            p = p.substringAfter('.')
        }
        return false
    }

    /** JavaScript that hides leftover ad boxes, or null when there is nothing to do. */
    fun cosmeticScript(pageHost: String?): String? {
        if (!enabled || !cosmetic || isAllowed(pageHost)) return null
        return rules.script.ifEmpty { null }
    }

    private fun isThirdParty(requestHost: String, pageHost: String?): Boolean {
        if (pageHost == null) return true
        return site(requestHost) != site(pageHost.lowercase())
    }

    /** Rough registrable domain: last two labels, or three for names like example.co.uk. */
    private fun site(host: String): String {
        val parts = host.split('.')
        if (parts.size <= 2) return host
        val n = if (parts.last().length == 2 && parts[parts.size - 2] in secondLevel) 3 else 2
        return parts.takeLast(n).joinToString(".")
    }

    // ---- loading lists -----------------------------------------------------------------

    private fun reload() {
        val all = HashSet<String>(builtin)
        val third = HashSet<String>()
        val allow = HashSet<String>()
        val selectors = LinkedHashSet<String>()

        dir.listFiles { f -> f.name.endsWith(".txt") }?.forEach { file ->
            try {
                file.bufferedReader().useLines { seq -> seq.forEach { parse(it, all, third, allow, selectors) } }
            } catch (_: Exception) {
                // A broken file is skipped; the others still load.
            }
        }
        val css = selectors.take(MAX_COSMETIC).joinToString("\n") { "$it{display:none!important}" }
        val script = if (css.isEmpty()) "" else
            "(function(){try{var s=document.getElementById('__comet_hide');if(!s){s=document.createElement('style');" +
                "s.id='__comet_hide';(document.head||document.documentElement).appendChild(s);}" +
                "if(!s.textContent)s.textContent=" + JSONObject.quote(css) + ";}catch(e){}})();"
        rules = Rules(all, third, allow, script)
        ruleCount = all.size + third.size
    }

    private fun parse(
        raw: String,
        all: MutableSet<String>, third: MutableSet<String>, allow: MutableSet<String>,
        selectors: MutableSet<String>,
    ) {
        val line = raw.trim()
        if (line.isEmpty() || line[0] == '!' || line[0] == '[') return

        if (line.startsWith("##")) {
            val sel = line.substring(2)
            if (sel.length in 2..200 && sel[0] != '^' && sel[0] != '+' && badSelector.none { sel.contains(it) }) {
                selectors.add(sel)
            }
            return
        }
        if (line[0] == '#') return // comment in a hosts file

        if (line.startsWith("@@||")) {
            domainRule.matchEntire(line.substring(2).lowercase())?.let { m ->
                if (m.groupValues[2].isEmpty()) allow.add(m.groupValues[1])
            }
            return
        }

        val m = domainRule.matchEntire(line.lowercase())
        if (m != null) {
            val d = m.groupValues[1]
            if (d.all { it.isDigit() || it == '.' }) return
            when (m.groupValues[2]) {
                "" -> all.add(d)
                "third-party", "3p" -> third.add(d)
            }
            return
        }
        hostsLine.find(line.lowercase())?.let { h ->
            val d = h.groupValues[1]
            if (!d.all { it.isDigit() || it == '.' }) all.add(d)
        }
    }

    // ---- updating lists ----------------------------------------------------------------

    /** Downloads fresh copies of every list. Safe to call while one is already running. */
    fun update() {
        if (updating) return
        scope.launch { runUpdate() }
    }

    private fun runUpdate() {
        if (updating) return
        updating = true
        status = "Updating filter lists…"
        var ok = 0
        val failed = mutableListOf<String>()
        dir.mkdirs()
        for ((name, url) in lists) {
            try {
                val tmp = File(dir, "$name.tmp")
                client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    r.body!!.byteStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
                }
                if (tmp.length() < 1000) throw IOException("list looks empty")
                tmp.copyTo(File(dir, "$name.txt"), overwrite = true)
                tmp.delete()
                ok++
            } catch (_: Exception) {
                failed.add(name)
            }
        }
        reload()
        if (ok > 0) {
            lastUpdated = System.currentTimeMillis()
            prefs.edit().putLong("updated", lastUpdated).apply()
        }
        status = when {
            failed.isEmpty() -> "Updated $ok lists"
            ok == 0 -> "Could not download any list. Check your connection."
            else -> "Updated $ok lists. Failed: ${failed.joinToString()}"
        }
        updating = false
    }
}
