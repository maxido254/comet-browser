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

    private const val T_SCRIPT = 1
    private const val T_IMAGE = 2
    private const val T_CSS = 4
    private const val T_MEDIA = 8
    private const val T_FONT = 16

    /** A filter that looks at the whole address (path and all), not only the host. */
    private class UrlRule(
        val pattern: String, val hostAnchor: Boolean, val startAnchor: Boolean, val endAnchor: Boolean,
        val party: Int, val types: Int, val domains: List<String>, val notDomains: List<String>,
    ) {
        private val regex: Regex by lazy(LazyThreadSafetyMode.PUBLICATION) {
            val sb = StringBuilder()
            if (hostAnchor) sb.append("^[a-z0-9+.-]+://(?:[^/?#]*\\.)?") else if (startAnchor) sb.append("^")
            for (c in pattern) when (c) {
                '*' -> sb.append(".*")
                '^' -> sb.append("(?:[^\\w\\-.%]|$)")
                else -> sb.append(Regex.escape(c.toString()))
            }
            if (endAnchor) sb.append("$")
            Regex(sb.toString())
        }

        fun matches(url: String, inferred: Int, third: Boolean, pageHost: String?): Boolean {
            if (types != 0 && (types and inferred) == 0) return false
            if (party == 1 && !third) return false
            if (party == 2 && third) return false
            if (domains.isNotEmpty() || notDomains.isNotEmpty()) {
                val ph = pageHost ?: return false
                if (notDomains.any { ph == it || ph.endsWith(".$it") }) return false
                if (domains.isNotEmpty() && domains.none { ph == it || ph.endsWith(".$it") }) return false
            }
            return regex.containsMatchIn(url)
        }
    }

    private class Rules(
        val blockAll: Set<String>,
        val blockThird: Set<String>,
        val allow: Set<String>,
        val css: String,
        val urlBlock: Map<String, List<UrlRule>>,
        val urlAllow: Map<String, List<UrlRule>>,
        val hostCss: Map<String, List<String>>,
        val hostCssOff: Map<String, Set<String>>,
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

    @Volatile private var rules = Rules(builtin, emptySet(), emptySet(), "", emptyMap(), emptyMap(), emptyMap(), emptyMap())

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
        "ublock" to "https://ublockorigin.github.io/uAssets/filters/filters.txt",
        "ublock-unbreak" to "https://ublockorigin.github.io/uAssets/filters/unbreak.txt",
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

    fun shouldBlock(url: String, host: String?, pageHost: String?): Boolean {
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
        if (r.urlBlock.isEmpty()) return false
        // Rules that look at the whole address (paths, file types, which page asked).
        val lower = url.lowercase()
        val tokens = tokensOf(lower)
        val inferred = inferType(lower)
        val third = isThirdParty(h, pageHost)
        val ph = pageHost?.lowercase()
        var hit = false
        for (t in tokens) {
            val list = r.urlBlock[t] ?: continue
            if (list.any { it.matches(lower, inferred, third, ph) }) { hit = true; break }
        }
        if (!hit) return false
        for (t in tokens) {
            val list = r.urlAllow[t] ?: continue
            if (list.any { it.matches(lower, inferred, third, ph) }) return false
        }
        return true
    }

    private fun tokensOf(lowerUrl: String): List<String> {
        val out = LinkedHashSet<String>()
        var i = 0
        val n = lowerUrl.length
        while (i < n) {
            if (lowerUrl[i].isLetterOrDigit() && lowerUrl[i].code < 128) {
                var j = i
                while (j < n && lowerUrl[j].isLetterOrDigit() && lowerUrl[j].code < 128) j++
                if (j - i >= 3) out.add(lowerUrl.substring(i, j))
                i = j
            } else i++
        }
        return out.toList()
    }

    private fun inferType(lowerUrl: String): Int {
        val path = lowerUrl.substringBefore('?').substringBefore('#')
        return when (path.substringAfterLast('.', "")) {
            "js", "mjs" -> T_SCRIPT
            "css" -> T_CSS
            "png", "jpg", "jpeg", "gif", "webp", "svg", "ico", "avif", "bmp" -> T_IMAGE
            "mp4", "webm", "m4v", "mp3", "m4a", "ogg", "m3u8", "ts" -> T_MEDIA
            "woff", "woff2", "ttf", "otf" -> T_FONT
            else -> 0
        }
    }

    /** JavaScript that hides leftover ad boxes, or null when there is nothing to do. */
    fun cosmeticScript(pageHost: String?): String? {
        if (!enabled || !cosmetic || isAllowed(pageHost)) return null
        val r = rules
        val sb = StringBuilder(r.css)
        val ph = pageHost?.lowercase()
        if (ph != null) {
            val off = HashSet<String>()
            var p: String = ph
            while (p.contains('.')) { r.hostCssOff[p]?.let { off.addAll(it) }; p = p.substringAfter('.') }
            p = ph
            while (p.contains('.')) {
                r.hostCss[p]?.forEach { if (it !in off) sb.append(it).append("{display:none!important}\n") }
                p = p.substringAfter('.')
            }
        }
        if (sb.isEmpty()) return null
        return "(function(){try{var s=document.getElementById('__comet_hide');if(!s){s=document.createElement('style');" +
            "s.id='__comet_hide';(document.head||document.documentElement).appendChild(s);}" +
            "s.textContent=" + JSONObject.quote(sb.toString()) + ";}catch(e){}})();"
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

    private class Builder {
        val all = HashSet<String>(builtin)
        val third = HashSet<String>()
        val allow = HashSet<String>()
        val selectors = LinkedHashSet<String>()
        val urlBlock = HashMap<String, MutableList<UrlRule>>()
        val urlAllow = HashMap<String, MutableList<UrlRule>>()
        val hostCss = HashMap<String, MutableList<String>>()
        val hostCssOff = HashMap<String, MutableSet<String>>()
        var hostCssCount = 0
        var urlCount = 0
    }

    private fun reload() {
        val b = Builder()
        dir.listFiles { f -> f.name.endsWith(".txt") }?.forEach { file ->
            try {
                file.bufferedReader().useLines { seq -> seq.forEach { parse(it, b) } }
            } catch (_: Exception) {
                // A broken file is skipped; the others still load.
            }
        }
        val css = b.selectors.take(MAX_COSMETIC).joinToString("\n") { "$it{display:none!important}" }
        rules = Rules(b.all, b.third, b.allow, css, b.urlBlock, b.urlAllow, b.hostCss, b.hostCssOff)
        ruleCount = b.all.size + b.third.size + b.urlCount
    }

    private val typeNames = mapOf(
        "script" to T_SCRIPT, "image" to T_IMAGE, "stylesheet" to T_CSS, "css" to T_CSS,
        "media" to T_MEDIA, "font" to T_FONT,
    )
    private val ignoredTypes = setOf("xmlhttprequest", "xhr", "subdocument", "ping", "other", "object", "websocket")
    private val harmless = setOf("important", "match-case", "all")
    private val hostPart = Regex("""^[a-z0-9][a-z0-9.,-]*$""")

    private fun parseCosmeticWithHost(line: String, b: Builder): Boolean {
        val off = line.indexOf("#@#")
        val on = line.indexOf("##")
        val i = if (off > 0) off else on
        if (i <= 0) return false
        val hosts = line.substring(0, i).lowercase()
        if (!hostPart.matches(hosts)) return false
        val selector = line.substring(i + (if (off > 0) 3 else 2))
        if (selector.length !in 2..200 || selector[0] == '^' || selector[0] == '+' || badSelector.any { selector.contains(it) }) return true
        for (h in hosts.split(',')) {
            if (off > 0) b.hostCssOff.getOrPut(h) { HashSet() }.add(selector)
            else if (b.hostCssCount < 20000) { b.hostCss.getOrPut(h) { ArrayList() }.add(selector); b.hostCssCount++ }
        }
        return true
    }

    private fun parseUrlRule(raw: String, b: Builder) {
        var l = raw
        val exception = l.startsWith("@@")
        if (exception) l = l.substring(2)
        var opts = ""
        val dollar = l.lastIndexOf('$')
        if (dollar >= 0) { opts = l.substring(dollar + 1); l = l.substring(0, dollar) }
        if (l.length < 4 || (l.startsWith("/") && l.endsWith("/"))) return
        var party = 0
        var types = 0
        var sawIgnored = false
        val inc = ArrayList<String>()
        val exc = ArrayList<String>()
        if (opts.isNotEmpty()) for (o in opts.lowercase().split(',')) {
            when {
                o == "third-party" || o == "3p" -> party = 1
                o == "~third-party" || o == "~3p" || o == "first-party" || o == "1p" -> party = 2
                o in typeNames -> types = types or typeNames.getValue(o)
                o in ignoredTypes -> sawIgnored = true
                o in harmless -> {}
                o.startsWith("domain=") -> o.substring(7).split('|').forEach { d ->
                    if (d.startsWith("~")) exc.add(d.substring(1)) else if (d.isNotEmpty()) inc.add(d)
                }
                else -> return // options Comet cannot honour (csp, redirect, popup, negated types...)
            }
        }
        if (types == 0 && sawIgnored) return // only applies to file kinds Comet cannot tell apart
        var pat = l.lowercase()
        var host = false
        var start = false
        var end = false
        if (pat.startsWith("||")) { host = true; pat = pat.substring(2) }
        else if (pat.startsWith("|")) { start = true; pat = pat.substring(1) }
        if (pat.endsWith("|")) { end = true; pat = pat.dropLast(1) }
        if (pat.length < 3) return
        // Pick the longest whole word in the rule to index it by.
        var best: String? = null
        var i = 0
        while (i < pat.length) {
            if (pat[i].isLetterOrDigit() && pat[i].code < 128) {
                var j = i
                while (j < pat.length && pat[j].isLetterOrDigit() && pat[j].code < 128) j++
                val leftOk = if (i == 0) (host || start) else pat[i - 1] != '*'
                val rightOk = if (j == pat.length) (end || false) else pat[j] != '*'
                if (j - i >= 3 && leftOk && rightOk && (best == null || j - i > best.length)) best = pat.substring(i, j)
                i = j
            } else i++
        }
        val token = best ?: return
        val rule = UrlRule(pat, host, start, end, party, types, inc, exc)
        val target = if (exception) b.urlAllow else b.urlBlock
        if (target.getOrPut(token) { ArrayList() }.size < 400) { target.getValue(token).add(rule); b.urlCount++ }
    }

    private fun parse(raw: String, b: Builder) {
        val line = raw.trim()
        if (line.isEmpty() || line[0] == '!' || line[0] == '[') return

        if (line.startsWith("##")) {
            val sel = line.substring(2)
            if (sel.length in 2..200 && sel[0] != '^' && sel[0] != '+' && badSelector.none { sel.contains(it) }) {
                b.selectors.add(sel)
            }
            return
        }
        if (line[0] == '#') return // comment in a hosts file
        if (line.contains("##") || line.contains("#@#")) { parseCosmeticWithHost(line, b); return }
        if (line.contains("#?#") || line.contains("#\$#") || line.contains("#%#")) return

        if (line.startsWith("@@||")) {
            val m = domainRule.matchEntire(line.substring(2).lowercase())
            if (m != null) { if (m.groupValues[2].isEmpty()) b.allow.add(m.groupValues[1]); return }
            parseUrlRule(line, b)
            return
        }

        val m = domainRule.matchEntire(line.lowercase())
        if (m != null) {
            val d = m.groupValues[1]
            if (d.all { it.isDigit() || it == '.' }) return
            when (m.groupValues[2]) {
                "" -> b.all.add(d)
                "third-party", "3p" -> b.third.add(d)
                else -> parseUrlRule(line, b)
            }
            return
        }
        val hl = hostsLine.find(line.lowercase())
        if (hl != null) {
            val d = hl.groupValues[1]
            if (!d.all { it.isDigit() || it == '.' }) b.all.add(d)
            return
        }
        parseUrlRule(line, b)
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
