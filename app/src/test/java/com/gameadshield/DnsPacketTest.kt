package com.gameadshield

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsPacketTest {

    private fun query(name: String, type: Int, id: Int = 0x1234): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf((id shr 8).toByte(), id.toByte(), 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0))
        for (label in name.split('.')) {
            out.write(label.length)
            out.write(label.toByteArray())
        }
        out.write(0)
        out.write(byteArrayOf(0, type.toByte(), 0, 1))
        return out.toByteArray()
    }

    @Test
    fun parsesQuestionAndLowercasesName() {
        val q = DnsPacket.parseQuestion(query("Ads.Example.COM", 1))
        assertNotNull(q)
        assertEquals("ads.example.com", q!!.name)
        assertEquals(1, q.type)
    }

    @Test
    fun rejectsResponsesAndGarbage() {
        val resp = query("a.com", 1)
        resp[2] = 0x81.toByte() // QR bit set
        assertNull(DnsPacket.parseQuestion(resp))
        assertNull(DnsPacket.parseQuestion(ByteArray(5)))
    }

    @Test
    fun blockedAnswerForARecordIsZeroAddress() {
        val m = query("ads.example.com", DnsPacket.TYPE_A)
        val q = DnsPacket.parseQuestion(m)!!
        val r = DnsPacket.blockedReply(m, q)
        assertEquals(0x12, r[0].toInt())
        assertEquals(0x34, r[1].toInt())
        assertEquals(0x8180, DnsPacket.u16(r, 2))
        assertEquals(1, DnsPacket.u16(r, 6)) // one answer
        assertArrayEquals(ByteArray(4), r.copyOfRange(r.size - 4, r.size))
        assertEquals(4, DnsPacket.u16(r, r.size - 6)) // RDLENGTH
    }

    @Test
    fun blockedAnswerForOtherTypesHasNoAnswers() {
        val m = query("ads.example.com", 65) // HTTPS record
        val q = DnsPacket.parseQuestion(m)!!
        val r = DnsPacket.blockedReply(m, q)
        assertEquals(0, DnsPacket.u16(r, 6))
        assertEquals(0, DnsPacket.u16(r, 2) and 0xF) // rcode NOERROR
    }

    @Test
    fun udpPacketRoundTripAndChecksum() {
        val payload = query("example.com", 1)
        val src = byteArrayOf(10, 111, 222.toByte(), 2)
        val dst = byteArrayOf(10, 111, 222.toByte(), 1)
        val pkt = DnsPacket.buildUdp(src, dst, 40000, 53, payload)!!
        // A valid IPv4 header sums (with its checksum) to 0xFFFF, so the complement is 0.
        assertEquals(0, DnsPacket.checksum(pkt, 0, 20))
        val udp = DnsPacket.parseUdp(pkt, pkt.size)!!
        assertArrayEquals(src, udp.srcIp)
        assertArrayEquals(dst, udp.dstIp)
        assertEquals(40000, udp.srcPort)
        assertEquals(53, udp.dstPort)
        assertArrayEquals(payload, udp.payload)
    }

    @Test
    fun oversizedPayloadIsRefused() {
        val ip = ByteArray(4)
        assertNull(DnsPacket.buildUdp(ip, ip, 1, 2, ByteArray(1473)))
    }

    @Test
    fun blocklistMatchesSubdomainsButNotParents() {
        val list = Blocklist.parse(sequenceOf("# comment", "ads.example.com", "0.0.0.0 tracker.test  # hosts style", ""))
        assertTrue(list.isBlocked("ads.example.com"))
        assertTrue(list.isBlocked("x.y.ads.example.com"))
        assertTrue(list.isBlocked("tracker.test"))
        assertFalse(list.isBlocked("example.com"))
        assertFalse(list.isBlocked("notads.example.com"))
    }
}
