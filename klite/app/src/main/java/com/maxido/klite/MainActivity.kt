package com.maxido.klite

import android.app.Activity
import android.app.AlertDialog
import android.widget.Toast
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import java.text.DateFormat
import java.util.Date
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val BG = Color.parseColor("#070A11")
    private val SURF = Color.parseColor("#111A2E")
    private val PRI = Color.parseColor("#8FD6FF")
    private val DIM = Color.parseColor("#93A2C2")
    private lateinit var regular: Typeface
    private lateinit var medium: Typeface
    private val ui = Handler(Looper.getMainLooper())
    private var screen = "main"
    private var tick: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        regular = resources.getFont(R.font.poppins_regular)
        medium = resources.getFont(R.font.poppins_medium)
        thread { Blocklist.ensureLoaded(this) }
        if (savedInstanceState == null) showSplash() else showMain()
        // Refresh the lists in the background when they are older than three days.
        if (System.currentTimeMillis() - Prefs.listsUpdated > 3L * 24 * 3600 * 1000) thread { Blocklist.update(this) }
    }

    override fun onDestroy() { tick?.let { ui.removeCallbacks(it) }; super.onDestroy() }

    // ---- small helpers --------------------------------------------------------------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Float = 15f, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); typeface = if (bold) medium else regular
    }

    private fun card(vararg kids: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { setColor(SURF); cornerRadius = dp(14).toFloat() }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        kids.forEach { addView(it) }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
    }

    private fun button(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 15f; typeface = medium; setTextColor(Color.parseColor("#041018")); gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(PRI); cornerRadius = dp(12).toFloat() }
        setPadding(dp(18), dp(11), dp(18), dp(11))
        setOnClickListener { onClick() }
    }

    private fun row(title: String, sub: String?, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { setColor(SURF); cornerRadius = dp(14).toFloat() }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        addView(text(title, 15f, Color.WHITE, true))
        if (sub != null) addView(text(sub, 12f, DIM))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        setOnClickListener { onClick() }
    }

    private fun page(title: String, back: Boolean, build: LinearLayout.() -> Unit): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(34), dp(16), dp(8))
            if (back) addView(text("‹", 30f, PRI).apply { setPadding(dp(14), 0, dp(14), dp(4)); setOnClickListener { showMain() } })
            addView(text(title, 22f, Color.WHITE, true).apply { if (!back) setPadding(dp(12), 0, 0, 0) })
        }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(24)); build() }
        root.addView(bar)
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        return root
    }

    private fun stopTick() { tick?.let { ui.removeCallbacks(it) }; tick = null }

    private fun every(ms: Long, f: () -> Unit) {
        stopTick()
        val r = object : Runnable { override fun run() { f(); ui.postDelayed(this, ms) } }
        tick = r; ui.post(r)
    }

    // ---- screens --------------------------------------------------------------------

    private fun showSplash() {
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(BG)
            addView(ImageView(this@MainActivity).apply { setImageResource(R.mipmap.ic_launcher) }, LinearLayout.LayoutParams(dp(110), dp(110)))
            addView(text("K-Lite", 30f, Color.WHITE, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(160)) })
            addView(text("Created and designed by Maxx and Knight", 12f, DIM).apply { gravity = Gravity.CENTER })
        }
        setContentView(v)
        ui.postDelayed({ if (screen == "main") showMain() }, 1400)
    }

    private inner class PowerButton : View(this) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        var on = false
        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val r = minOf(cx, cy) - dp(8)
            p.style = Paint.Style.FILL; p.color = if (on) Color.parseColor("#12304A") else SURF
            c.drawCircle(cx, cy, r, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(5).toFloat(); p.strokeCap = Paint.Cap.ROUND
            p.color = if (on) PRI else DIM
            c.drawCircle(cx, cy, r, p)
            val ir = r * 0.36f
            c.drawArc(RectF(cx - ir, cy - ir + dp(3), cx + ir, cy + ir + dp(3)), -50f, 280f, false, p)
            c.drawLine(cx, cy - ir - dp(8), cx, cy - dp(2), p)
        }
    }

    private fun showMain() {
        screen = "main"; stopTick()
        val power = PowerButton().apply {
            setOnClickListener { if (KLiteVpnService.running) turnOff() else turnOn() }
        }
        val status = text("", 20f, Color.WHITE, true).apply { gravity = Gravity.CENTER }
        val sub = text("", 13f, DIM).apply { gravity = Gravity.CENTER }
        val blockedNum = text("0", 26f, PRI, true)
        val totalNum = text("0", 26f, Color.WHITE, true)
        val hint = text("", 12f, Color.parseColor("#FFC98A")).apply { gravity = Gravity.CENTER }
        var onSince = 0L
        val v = page("K-Lite", false) {
            addView(power, LinearLayout.LayoutParams(-1, dp(220)))
            addView(status, LinearLayout.LayoutParams(-1, -2))
            addView(sub, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(card(blockedNum, text("ads and trackers blocked", 12f, DIM)), LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) })
                addView(card(totalNum, text("websites checked", 12f, DIM)), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(5) })
            })
            addView(hint, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
            addView(row("Test blocking", "Check that ads are being stopped") { runTest() })
            addView(row("Apps", "Choose which apps are covered") { showApps() })
            addView(row("Lookups", "See what apps ask for and block more") { showActivity() })
            addView(row("Filter lists", "${Blocklist.count} names") { showLists() })
            addView(row("Allowed websites", "Sites that must never be blocked") { showAllowed() })
            addView(row("DNS server", "Currently ${dnsName(Prefs.upstream)}") { pickDns() })
            addView(text("Created by Maxido Studios and Inc 2026", 11f, DIM).apply { gravity = Gravity.CENTER; setPadding(0, dp(18), 0, 0) })
        }
        setContentView(v)
        every(700) {
            val on = KLiteVpnService.running
            power.on = on; power.invalidate()
            status.text = if (on) "Protected" else "Off"
            sub.text = if (on) "Ads and trackers are blocked in your apps" else "Tap the button to start"
            blockedNum.text = (Prefs.blockedTotal + Stats.blocked).toString()
            totalNum.text = Stats.total.toString()
            if (on && onSince == 0L) onSince = System.currentTimeMillis()
            if (!on) onSince = 0L
            hint.text = if (on && Stats.total == 0L && System.currentTimeMillis() - onSince > 8000)
                "No lookups seen yet. In Android settings, set Private DNS to Off, then try again." else ""
        }
    }

    private fun runTest() {
        if (!KLiteVpnService.running) {
            AlertDialog.Builder(this).setMessage("Turn K-Lite on first, then run the test.").setPositiveButton("OK", null).show()
            return
        }
        thread {
            fun look(host: String): String = try {
                val a = java.net.InetAddress.getAllByName(host).map { it.hostAddress ?: "" }
                if (a.all { it == "0.0.0.0" || it == "::" || it == "::0" }) "blocked" else "reached"
            } catch (_: Exception) { "no answer" }
            val rnd = System.currentTimeMillis() % 100000
            val ad = look("test$rnd.doubleclick.net")
            val ok = look("example.com")
            val msg = "Ad server: " + (if (ad == "blocked") "blocked ✓" else "NOT blocked ($ad)") +
                "\nNormal website: " + (if (ok == "reached") "works ✓" else "problem ($ok)") +
                "\nLookups seen: ${Stats.total}" +
                (if (ad != "blocked") "\n\nIf the ad server was not blocked, set Private DNS to Off in Android settings (Network > Private DNS) and test again." else "")
            ui.post { AlertDialog.Builder(this).setTitle("Test result").setMessage(msg).setPositiveButton("OK", null).show() }
        }
    }

    private fun dnsName(ip: String) = when (ip) { "1.1.1.1" -> "Cloudflare"; "8.8.8.8" -> "Google"; "9.9.9.9" -> "Quad9"; "94.140.14.14" -> "AdGuard DNS"; else -> ip }

    private fun pickDns() {
        val ips = listOf("94.140.14.14", "1.1.1.1", "8.8.8.8", "9.9.9.9")
        AlertDialog.Builder(this).setTitle("DNS server")
            .setSingleChoiceItems(arrayOf("AdGuard DNS (blocks ads itself, 94.140.14.14)", "Cloudflare (1.1.1.1)", "Google (8.8.8.8)", "Quad9 (9.9.9.9)"), ips.indexOf(Prefs.upstream)) { d, i ->
                Prefs.upstream = ips[i]; d.dismiss()
                if (KLiteVpnService.running) KLiteVpnService.send(this, KLiteVpnService.ACTION_RESTART)
                showMain()
            }.show()
    }

    private fun turnOn() {
        val i = VpnService.prepare(this)
        if (i != null) startActivityForResult(i, 7) else KLiteVpnService.send(this, KLiteVpnService.ACTION_START)
        if (Prefs.listsUpdated == 0L) thread { Blocklist.update(this) }
    }

    private fun turnOff() { Prefs.blockedTotal += Stats.blocked; Stats.blocked = 0; KLiteVpnService.send(this, KLiteVpnService.ACTION_STOP) }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == 7 && resultCode == RESULT_OK) KLiteVpnService.send(this, KLiteVpnService.ACTION_START)
    }

    private fun showApps() {
        screen = "apps"; stopTick()
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, 0).map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first != packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
        val excluded = Prefs.excluded.toMutableSet()
        val list = ListView(this).apply {
            divider = null; setBackgroundColor(BG); setPadding(dp(16), 0, dp(16), dp(16)); clipToPadding = false
            adapter = object : BaseAdapter() {
                override fun getCount() = apps.size
                override fun getItem(p: Int) = apps[p]
                override fun getItemId(p: Int) = p.toLong()
                override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
                    val (pkg, label) = apps[p]
                    return LinearLayout(this@MainActivity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(8), 0, dp(8))
                        addView(ImageView(this@MainActivity).apply { try { setImageDrawable(pm.getApplicationIcon(pkg)) } catch (_: Exception) { } }, LinearLayout.LayoutParams(dp(38), dp(38)))
                        addView(text(label, 15f).apply { setPadding(dp(14), 0, dp(8), 0) }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(Switch(this@MainActivity).apply {
                            isChecked = pkg !in excluded
                            setOnCheckedChangeListener { _, on ->
                                if (on) excluded.remove(pkg) else excluded.add(pkg)
                                Prefs.excluded = excluded.toSet()
                                if (KLiteVpnService.running) KLiteVpnService.send(this@MainActivity, KLiteVpnService.ACTION_RESTART)
                            }
                        })
                    }
                }
            }
        }
        val root = page("Apps", true) {
            addView(text("Turn an app off here if it stops working while K-Lite is on.", 12f, DIM).apply { setPadding(0, 0, 0, dp(6)) })
        }
        (root as LinearLayout).addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun showActivity() {
        screen = "activity"
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var onlyBlocked = false
        val v = page("Lookups", true) {
            addView(text("Every website name your apps ask for. Tap one to block it (or to let it through again). Use this to catch ads that no list knows: open the app, watch what it asks for, and block the ad servers.", 12f, DIM).apply { setPadding(0, 0, 0, dp(10)) })
            addView(LinearLayout(this@MainActivity).apply {
                addView(button("Clear") { Stats.clear() }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) })
                addView(button("Blocked only") { onlyBlocked = !onlyBlocked })
            }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(12) })
            addView(box)
        }
        setContentView(v)
        val fmt = DateFormat.getTimeInstance(DateFormat.MEDIUM)
        every(1500) {
            box.removeAllViews()
            val l = Stats.recentList().filter { !onlyBlocked || it.blocked }
            if (l.isEmpty()) box.addView(text(if (KLiteVpnService.running) "Nothing yet. Use another app for a moment." else "Turn K-Lite on to see lookups.", 14f, DIM))
            for (e in l.take(150)) box.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(6))
                addView(text((if (e.blocked) "Blocked  " else "") + e.name, 14f))
                addView(text((if (e.app.isNotEmpty()) e.app + "  ·  " else "") + fmt.format(Date(e.time)), 11f, DIM))
                setOnClickListener { toggleName(e.name, e.blocked) }
            })
        }
    }

    /** Lets the person block a name an app asks for, or let a blocked one through. */
    private fun toggleName(name: String, wasBlocked: Boolean) {
        val parts = name.split('.')
        val base = if (parts.size > 2) parts.takeLast(2).joinToString(".") else name
        val b = AlertDialog.Builder(this).setTitle(name)
        if (wasBlocked) {
            b.setMessage("This name is blocked. Allow it again?")
            b.setPositiveButton("Allow") { _, _ ->
                Prefs.custom = Prefs.custom - name - base
                Prefs.allowed = Prefs.allowed + name
                Toast.makeText(this, "Allowed", Toast.LENGTH_SHORT).show()
            }
        } else {
            b.setMessage("Block this name, or everything under $base?")
            b.setPositiveButton("Block $base") { _, _ ->
                Prefs.custom = Prefs.custom + base; Prefs.allowed = Prefs.allowed - name - base
                Toast.makeText(this, "Blocked", Toast.LENGTH_SHORT).show()
            }
            b.setNeutralButton("Only this name") { _, _ ->
                Prefs.custom = Prefs.custom + name; Prefs.allowed = Prefs.allowed - name
                Toast.makeText(this, "Blocked", Toast.LENGTH_SHORT).show()
            }
        }
        b.setNegativeButton("Cancel", null).show()
    }

    private fun showLists() {
        screen = "lists"
        val info = text("", 14f)
        val st = text("", 12f, DIM)
        val v = page("Filter lists", true) {
            addView(card(info, st))
            addView(text("Lists used: Peter Lowe's ad servers, StevenBlack hosts, AdGuard DNS filter, AdAway, Hagezi Pro. They refresh by themselves every few days.", 12f, DIM).apply { setPadding(0, 0, 0, dp(14)) })
            addView(button("Update now") { thread { Blocklist.update(this@MainActivity) } })
        }
        setContentView(v)
        every(800) {
            info.text = "${Blocklist.count} names blocked"
            st.text = (if (Prefs.listsUpdated == 0L) "Using the built-in list. Not downloaded yet." else "Updated " + DateFormat.getDateTimeInstance().format(Date(Prefs.listsUpdated))) +
                (if (Blocklist.status.isNotEmpty()) "\n" + Blocklist.status else "")
        }
    }

    private fun showAllowed() {
        screen = "allowed"
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun refresh() {
            box.removeAllViews()
            val a = Prefs.allowed.sorted()
            if (a.isEmpty()) box.addView(text("No allowed websites.", 14f, DIM))
            for (d in a) box.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6))
                addView(text(d, 15f), LinearLayout.LayoutParams(0, -2, 1f))
                addView(text("Remove", 14f, PRI).apply { setPadding(dp(10), dp(6), dp(10), dp(6)); setOnClickListener { Prefs.allowed = Prefs.allowed - d; refresh() } })
            })
        }
        val input = EditText(this).apply {
            hint = "example.com"; setHintTextColor(DIM); setTextColor(Color.WHITE); typeface = regular
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI; setSingleLine()
        }
        val v = page("Allowed websites", true) {
            addView(text("A site you add here is never blocked, even if a list names it.", 12f, DIM).apply { setPadding(0, 0, 0, dp(10)) })
            addView(input, LinearLayout.LayoutParams(-1, -2))
            addView(button("Add") {
                val d = input.text.toString().trim().lowercase().removePrefix("https://").removePrefix("http://").substringBefore('/')
                if (d.contains('.')) { Prefs.allowed = Prefs.allowed + d; input.setText(""); refresh() }
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8); bottomMargin = dp(16) })
            addView(box)
        }
        setContentView(v)
        refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (screen != "main") showMain() else super.onBackPressed() }
}
