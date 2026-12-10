package com.gameadshield

/**
 * Pure packet helpers (no Android dependencies) so they can be unit-tested on the JVM.
 * Only IPv4 + UDP + plain DNS queries are handled; everything else is ignored by the filter.
 */
object DnsPacket {

    class Question(val name: String, val type: Int, val end: Int)

    class Udp(
        val srcIp: ByteArray,
        val dstIp: ByteArray,
        val srcPort: Int,
        val dstPort: Int,
        val payload: ByteArray,
    )

    const val TYPE_A = 1
    const val TYPE_AAAA = 28

    fun u16(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    fun put16(b: ByteArray, o: Int, v: Int) {
        b[o] = (v shr 8).toByte()
        b[o + 1] = v.toByte()
    }

    /** Standard Internet checksum (RFC 1071) over [len] bytes starting at [off]. */
    fun checksum(b: ByteArray, off: Int, len: Int): Int {
        var sum = 0
        var i = off
        val end = off + len
        while (i + 1 < end) {
            sum += ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < end) sum += (b[i].toInt() and 0xFF) shl 8
        while ((sum shr 16) != 0) sum = (sum and 0xFFFF) + (sum shr 16)
        return sum.inv() and 0xFFFF
    }

    /** Parses an IPv4/UDP packet read from the tun device. Returns null for anything else. */
    fun parseUdp(p: ByteArray, len: Int): Udp? {
        if (len < 28) return null
        if (((p[0].toInt() and 0xFF) shr 4) != 4) return null
        val ihl = (p[0].toInt() and 0x0F) * 4
        if (ihl < 20 || len < ihl + 8) return null
        if ((p[9].toInt() and 0xFF) != 17) return null
        // Fragmented datagrams (MF flag or non-zero offset) are not handled.
        if ((u16(p, 6) and 0x3FFF) != 0) return null
        val total = minOf(len, u16(p, 2))
        val udpLen = u16(p, ihl + 4)
        val payloadLen = minOf(udpLen - 8, total - ihl - 8)
        if (payloadLen < 0) return null
        return Udp(
            srcIp = p.copyOfRange(12, 16),
            dstIp = p.copyOfRange(16, 20),
            srcPort = u16(p, ihl),
            dstPort = u16(p, ihl + 2),
            payload = p.copyOfRange(ihl + 8, ihl + 8 + payloadLen),
        )
    }

    /** Builds an IPv4/UDP packet (UDP checksum 0 is legal over IPv4). Returns null if it would exceed 1500 bytes. */
    fun buildUdp(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray,
    ): ByteArray? {
        val total = 20 + 8 + payload.size
        if (total > 1500) return null
        val out = ByteArray(total)
        out[0] = 0x45
        put16(out, 2, total)
        put16(out, 6, 0x4000) // Don't Fragment
        out[8] = 64 // TTL
        out[9] = 17 // UDP
        System.arraycopy(srcIp, 0, out, 12, 4)
        System.arraycopy(dstIp, 0, out, 16, 4)
        put16(out, 10, checksum(out, 0, 20))
        put16(out, 20, srcPort)
        put16(out, 22, dstPort)
        put16(out, 24, 8 + payload.size)
        System.arraycopy(payload, 0, out, 28, payload.size)
        return out
    }

    /** Reads the first question of a standard DNS query. Null if it is not a plain query. */
    fun parseQuestion(m: ByteArray): Question? {
        if (m.size < 12) return null
        val flags = u16(m, 2)
        if ((flags and 0x8000) != 0) return null // a response, not a query
        if (((flags shr 11) and 0xF) != 0) return null // not a standard query (opcode 0)
        if (u16(m, 4) < 1) return null
        var i = 12
        val name = StringBuilder()
        while (true) {
            if (i >= m.size) return null
            val l = m[i].toInt() and 0xFF
            if (l == 0) {
                i++
                break
            }
            if ((l and 0xC0) != 0) return null // compression pointers do not occur in a first question
            if (i + 1 + l > m.size) return null
            if (name.isNotEmpty()) name.append('.')
            for (k in 0 until l) {
                name.append((m[i + 1 + k].toInt() and 0xFF).toChar().lowercaseChar())
            }
            i += 1 + l
        }
        if (i + 4 > m.size) return null
        return Question(name.toString(), u16(m, i), i + 4)
    }

    /**
     * Reply for a blocked name: A -> 0.0.0.0, AAAA -> ::, anything else -> NOERROR with no answers.
     * An unroutable address makes the app's connection fail immediately instead of hanging.
     */
    fun blockedReply(m: ByteArray, q: Question): ByteArray {
        val rdata: ByteArray? = when (q.type) {
            TYPE_A -> ByteArray(4)
            TYPE_AAAA -> ByteArray(16)
            else -> null
        }
        val qLen = q.end - 12
        val size = 12 + qLen + (if (rdata != null) 12 + rdata.size else 0)
        val r = ByteArray(size)
        r[0] = m[0]
        r[1] = m[1]
        val rd = u16(m, 2) and 0x0100
        put16(r, 2, 0x8000 or rd or 0x0080) // QR + copy of RD + RA, rcode NOERROR
        put16(r, 4, 1) // QDCOUNT
        put16(r, 6, if (rdata != null) 1 else 0) // ANCOUNT
        System.arraycopy(m, 12, r, 12, qLen)
        if (rdata != null) {
            val o = 12 + qLen
            put16(r, o, 0xC00C) // pointer to the name in the question
            put16(r, o + 2, q.type)
            put16(r, o + 4, 1) // class IN
            r[o + 9] = 5 // TTL = 5 seconds (bytes o+6..o+9)
            put16(r, o + 10, rdata.size)
            System.arraycopy(rdata, 0, r, o + 12, rdata.size)
        }
        return r
    }
}
