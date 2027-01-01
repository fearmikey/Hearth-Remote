package com.fearmikey.hearthremote.core.discovery

import com.fearmikey.hearthremote.core.api.ServiceRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread

class UnicastDnsSdTest {
    private class Packet(answers: Int) {
        val out = ByteArrayOutputStream()
        init { u16(0x4852); u16(0x8400); u16(0); u16(answers); u16(0); u16(0) }
        fun u16(v: Int) { out.write(v ushr 8); out.write(v and 0xff) }
        fun labels(vararg l: String) { l.forEach { val b = it.toByteArray(); out.write(b.size); out.write(b) } }
        fun rr(type: Int, data: ByteArray) { u16(type); u16(0x8001); u16(0); u16(120); u16(data.size); out.write(data) }
    }

    private fun data(block: Packet.() -> Unit): ByteArray = Packet(0).apply { out.reset(); block() }.out.toByteArray()

    /** PTR + SRV + TXT of one service; the instance's type is a compression pointer to the PTR's name. */
    private fun response(type: String, instance: String, port: Int, txt: String): ByteArray = Packet(3).apply {
        labels(type, "_tcp", "local"); out.write(0)
        rr(12, data { labels(instance); u16(0xc00c) })
        labels(instance); u16(0xc00c)
        rr(33, data { u16(0); u16(0); u16(port); labels("tv", "local"); out.write(0) })
        labels(instance); u16(0xc00c)
        rr(16, data { labels(txt) })
    }.out.toByteArray()

    @Test
    fun parsesCompressedAnswersFromSeveralPackets() {
        val a = UnicastDnsSd.Answers()
        assertEquals(2, a.missing().size)
        a.add(response("_companion-link", "Wall Art 2.0", 49153, "rpMd=AppleTV11,1"))
        assertEquals(1, a.missing().size)
        a.add(response("_airplay", "Wall Art 2.0", 7000, "deviceid=AA:BB"))
        assertTrue(a.missing().isEmpty())
        assertEquals(
            listOf(
                ServiceRecord(RecordMerger.COMPANION, "Wall Art 2.0", "h", 49153, mapOf("rpMd" to "AppleTV11,1")),
                ServiceRecord(RecordMerger.AIRPLAY, "Wall Art 2.0", "h", 7000, mapOf("deviceid" to "AA:BB")),
            ),
            a.records("h"),
        )
    }

    @Test
    fun malformedPacketsAreIgnored() {
        val good = response("_airplay", "TV", 7000, "a=b")
        for (n in good.indices) UnicastDnsSd.Answers().add(good.copyOf(n))
        val loop = Packet(1).apply { u16(0xc00c); rr(12, ByteArray(0)) }.out.toByteArray()
        UnicastDnsSd.Answers().run { add(loop); assertTrue(records("h").isEmpty()) }
    }

    @Test
    fun queriesAHostAndResendsWhatIsMissing() {
        DatagramSocket(0, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                val p = DatagramPacket(ByteArray(1500), 1500)
                fun reply(b: ByteArray) = server.send(DatagramPacket(b, b.size, p.socketAddress))
                try {
                    server.receive(p) // lost
                    server.receive(p); reply(response("_companion-link", "TV", 49153, "a=b"))
                    server.receive(p); reply(response("_airplay", "TV", 7000, "a=b"))
                } catch (_: java.io.IOException) {
                }
            }
            val r = UnicastDnsSd.query("127.0.0.1", server.localPort)
            assertEquals(listOf(49153, 7000), r.map { it.port })
        }
    }

    @Test
    fun noAnswerIsEmpty() {
        DatagramSocket(0, InetAddress.getLoopbackAddress()).use { assertTrue(UnicastDnsSd.query("127.0.0.1", it.localPort).isEmpty()) }
        assertTrue(UnicastDnsSd.query("does-not-exist.invalid").isEmpty())
    }

    /** Opt-in against real boxes: HEARTH_REAL_ATV=host[,host]. */
    @Test
    fun realAppleTv() {
        val hosts = System.getenv("HEARTH_REAL_ATV").orEmpty()
        assumeTrue(hosts.isNotEmpty())
        hosts.split(',').forEach { h ->
            val tv = RecordMerger.merge(UnicastDnsSd.query(h))
            println("$h -> $tv")
            assertEquals(1, tv.size)
        }
    }
}
