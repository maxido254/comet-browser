package com.maxido.klite

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * A "DNS-only" VPN. Only lookups of website names are sent through it; everything else (music, video,
 * downloads) goes straight to the internet as normal, so speed and battery are not affected.
 * Each name is checked against the lists: ad and tracker names get an empty answer, the rest are
 * passed on to a normal DNS server.
 */
class KLiteVpnService : VpnService() {
    companion object {
        const val ACTION_START = "com.maxido.klite.START"
        const val ACTION_STOP = "com.maxido.klite.STOP"
        const val ACTION_RESTART = "com.maxido.klite.RESTART"
        private val DNS_IP = byteArrayOf(10, 111, 222.toByte(), 1)
        // Well-known public DNS servers: apps that talk to these directly are caught as well.
        private val PUBLIC_DNS = listOf("94.140.14.14", "94.140.15.15", "1.1.1.1", "1.0.0.1", "8.8.8.8", "8.8.4.4", "9.9.9.9", "149.112.112.112", "208.67.222.222", "208.67.220.220")
        private val WATCHED: List<ByteArray> = listOf(DNS_IP) + PUBLIC_DNS.map { s -> s.split('.').map { it.toInt().toByte() }.toByteArray() }
        @Volatile var running = false

        fun send(ctx: Context, action: String) {
            ctx.startService(Intent(ctx, KLiteVpnService::class.java).setAction(action))
        }
    }

    private var tun: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    private val pool = Executors.newFixedThreadPool(8)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Prefs.init(this)
        when (intent?.action) {
            ACTION_STOP -> { stopVpn(); Prefs.on = false; stopSelf(); return START_NOT_STICKY }
            ACTION_RESTART -> { stopVpn(); startVpn() }
            else -> startVpn()
        }
        return START_STICKY
    }

    private fun startVpn() {
        if (running) return
        // Loading the big lists takes seconds, so do it off the main thread; the built-in names work meanwhile.
        Thread { Blocklist.ensureLoaded(this) }.start()
        val b = Builder()
            .setSession("K-Lite")
            .setMtu(1500)
            .addAddress("10.111.222.2", 32)
            .addDnsServer("10.111.222.1")
            .addRoute("10.111.222.1", 32)
            .setBlocking(true)
        for (ip in PUBLIC_DNS) { try { b.addRoute(ip, 32) } catch (_: Exception) { } }
        for (pkg in Prefs.excluded) { try { b.addDisallowedApplication(pkg) } catch (_: Exception) { } }
        val t = try { b.establish() } catch (_: Exception) { null }
        if (t == null) { Prefs.on = false; return }
        tun = t
        running = true
        Prefs.on = true
        val up = try { InetAddress.getByName(Prefs.upstream) } catch (_: Exception) { InetAddress.getByName("1.1.1.1") }
        reader = Thread({ loop(t, up) }, "klite-dns").also { it.isDaemon = true; it.start() }
    }

    private fun loop(t: ParcelFileDescriptor, upstream: InetAddress) {
        val input = FileInputStream(t.fileDescriptor)
        val output = FileOutputStream(t.fileDescriptor)
        val buf = ByteArray(32767)
        try {
            while (running) {
                val n = input.read(buf)
                if (n <= 0) continue
                val q = Dns.parse(buf, n, WATCHED) ?: continue
                pool.execute { answer(q, upstream, output) }
            }
        } catch (_: Exception) {
        } finally {
            running = false
        }
    }

    /** Which app sent this lookup (Android 10 and newer); empty when it cannot be told. */
    private fun appOf(q: Dns.Query): String {
        if (android.os.Build.VERSION.SDK_INT < 29) return ""
        return try {
            val cm = getSystemService(android.net.ConnectivityManager::class.java)
            val uid = cm.getConnectionOwnerUid(
                17, java.net.InetSocketAddress(InetAddress.getByAddress(q.srcIp), q.srcPort), java.net.InetSocketAddress(InetAddress.getByAddress(q.dstIp), 53),
            )
            if (uid < 0) return ""
            val pm = packageManager
            val pkg = pm.getPackagesForUid(uid)?.firstOrNull() ?: return ""
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) { "" }
    }

    private fun answer(q: Dns.Query, upstream: InetAddress, out: FileOutputStream) {
        try {
            val app = appOf(q)
            if (q.name.isNotEmpty() && Blocklist.isBlocked(q.name)) {
                Stats.record(q.name, true, app)
                write(out, Dns.wrap(q, Dns.blockedAnswer(q)))
                return
            }
            Stats.record(q.name, false, app)
            DatagramSocket().use { s ->
                protect(s) // this lookup must not loop back into the VPN
                s.soTimeout = 4000
                s.send(DatagramPacket(q.dns, q.dns.size, upstream, 53))
                val reply = ByteArray(4096)
                val p = DatagramPacket(reply, reply.size)
                s.receive(p)
                write(out, Dns.wrap(q, reply.copyOf(p.length)))
            }
        } catch (_: Exception) {
            // No answer: the app will ask again.
        }
    }

    private fun write(out: FileOutputStream, packet: ByteArray) {
        synchronized(out) { out.write(packet) }
    }

    private fun stopVpn() {
        running = false
        try { tun?.close() } catch (_: Exception) { }
        tun = null
        reader?.interrupt()
        reader = null
    }

    override fun onRevoke() { stopVpn(); Prefs.init(this); Prefs.on = false; super.onRevoke() }
    override fun onDestroy() { stopVpn(); super.onDestroy() }
}
