package com.maxido.klite

/** Reads and writes the small DNS packets that pass through the VPN tunnel (IPv4 + UDP only). */
object Dns {
    class Query(
        val srcIp: ByteArray, val dstIp: ByteArray, val srcPort: Int,
        val dns: ByteArray, val name: String, val qtype: Int, val questionEnd: Int,
    )

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)

    /** Returns the question inside a packet addressed to [dnsIp] port 53, or null for anything else. */
    fun parse(p: ByteArray, len: Int, dnsIps: List<ByteArray>): Query? {
        if (len < 20 + 8 + 12) return null
        if ((p[0].toInt() shr 4) != 4) return null
        val ihl = (p[0].toInt() and 0x0f) * 4
        if (ihl < 20 || p[9].toInt() != 17 || len < ihl + 8 + 12) return null
        if (dnsIps.none { ip -> (0 until 4).all { p[16 + it] == ip[it] } }) return null
        if (u16(p, ihl + 2) != 53) return null
        val dnsLen = minOf(u16(p, ihl + 4) - 8, len - ihl - 8)
        if (dnsLen < 12) return null
        val dns = p.copyOfRange(ihl + 8, ihl + 8 + dnsLen)
        if ((u16(dns, 2) and 0x8000) != 0) return null // a reply, not a question
        if (u16(dns, 4) != 1) return Query(p.copyOfRange(12, 16), p.copyOfRange(16, 20), u16(p, ihl), dns, "", 0, 0)
        var i = 12
        val sb = StringBuilder()
        while (i < dns.size) {
            val l = dns[i].toInt() and 0xff
            if (l == 0) { i++; break }
            if ((l and 0xc0) != 0 || i + 1 + l > dns.size) return Query(p.copyOfRange(12, 16), p.copyOfRange(16, 20), u16(p, ihl), dns, "", 0, 0)
            if (sb.isNotEmpty()) sb.append('.')
            for (k in 1..l) sb.append((dns[i + k].toInt() and 0xff).toChar())
            i += 1 + l
        }
        if (i + 4 > dns.size) return Query(p.copyOfRange(12, 16), p.copyOfRange(16, 20), u16(p, ihl), dns, "", 0, 0)
        return Query(p.copyOfRange(12, 16), p.copyOfRange(16, 20), u16(p, ihl), dns, sb.toString().lowercase(), u16(dns, i), i + 4)
    }

    /** A DNS answer that points the name at nothing (0.0.0.0 / ::), so the app's request goes nowhere. */
    fun blockedAnswer(q: Query): ByteArray {
        val hasAnswer = q.qtype == 1 || q.qtype == 28
        val rdLen = if (q.qtype == 28) 16 else 4
        val question = q.dns.copyOfRange(12, q.questionEnd)
        val out = java.io.ByteArrayOutputStream()
        out.write(q.dns, 0, 2)
        out.write(byteArrayOf(0x81.toByte(), 0x80.toByte(), 0, 1, 0, if (hasAnswer) 1 else 0, 0, 0, 0, 0))
        out.write(question)
        if (hasAnswer) {
            out.write(byteArrayOf(0xc0.toByte(), 0x0c, (q.qtype shr 8).toByte(), q.qtype.toByte(), 0, 1, 0, 0, 0, 60, 0, rdLen.toByte()))
            out.write(ByteArray(rdLen))
        }
        return out.toByteArray()
    }

    private fun checksum(b: ByteArray, off: Int, len: Int): Int {
        var sum = 0
        var i = off
        while (i + 1 < off + len) { sum += ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff); i += 2 }
        while (sum shr 16 != 0) sum = (sum and 0xffff) + (sum shr 16)
        return sum.inv() and 0xffff
    }

    /** Puts a DNS answer back into an IP + UDP packet addressed to the app that asked. */
    fun wrap(q: Query, payload: ByteArray): ByteArray {
        val total = 20 + 8 + payload.size
        val p = ByteArray(total)
        p[0] = 0x45; p[2] = (total shr 8).toByte(); p[3] = total.toByte()
        p[6] = 0x40; p[8] = 64; p[9] = 17
        System.arraycopy(q.dstIp, 0, p, 12, 4)
        System.arraycopy(q.srcIp, 0, p, 16, 4)
        val c = checksum(p, 0, 20)
        p[10] = (c shr 8).toByte(); p[11] = c.toByte()
        p[20] = 0; p[21] = 53
        p[22] = (q.srcPort shr 8).toByte(); p[23] = q.srcPort.toByte()
        val ul = 8 + payload.size
        p[24] = (ul shr 8).toByte(); p[25] = ul.toByte()
        System.arraycopy(payload, 0, p, 28, payload.size)
        return p
    }
}
