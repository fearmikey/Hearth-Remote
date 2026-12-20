package com.fearmikey.hearthremote.core.nowplaying

import com.fearmikey.hearthremote.core.airplay.Bplist
import com.fearmikey.hearthremote.core.airplay.BplistException
import com.fearmikey.hearthremote.core.crypto.toHex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Binary plist codec checked against CPython plistlib (FMT_BINARY) output. */
class BplistTest {
    private val eventSetup = mapOf(
        "isRemoteControlOnly" to true,
        "osName" to "iPhone OS",
        "sourceVersion" to "550.10",
        "timingProtocol" to "None",
        "model" to "iPhone10,6",
        "deviceID" to "FF:70:79:61:74:76",
        "osVersion" to "14.7.1",
        "osBuildVersion" to "18G82",
        "macAddress" to "02:70:79:61:74:76",
        "sessionUUID" to "8C5A2D3E-1111-2222-3333-444455556666",
        "name" to "Hearth Remote",
    )

    private val streamSetup = mapOf(
        "streams" to listOf(
            mapOf(
                "controlType" to 2,
                "channelID" to "AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE",
                "seed" to 1234567890123456789L,
                "clientUUID" to "11111111-2222-3333-4444-555555555555",
                "type" to 130,
                "wantsDedicatedSocket" to true,
                "clientTypeUUID" to "1910A70F-DBC0-4242-AF95-115DB30604E1",
            ),
        ),
    )

    @Test fun writerMatchesPlistlib() {
        assertEquals(Golden.hex("bplist_event_setup").toHex(), Bplist.encode(eventSetup).toHex())
        assertEquals(Golden.hex("bplist_stream_setup").toHex(), Bplist.encode(streamSetup).toHex())
        assertEquals(
            Golden.hex("bplist_event_response").toHex(),
            Bplist.encode(mapOf("eventPort" to 51234, "timingPort" to 0)).toHex(),
        )
    }

    @Test fun readerParsesSetupBodies() {
        assertEquals(eventSetup, Bplist.decode(Golden.hex("bplist_event_setup")))
        val s = Bplist.decodeDict(Golden.hex("bplist_stream_setup"))
        val stream = (s["streams"] as List<*>)[0] as Map<*, *>
        assertEquals(1234567890123456789L, stream["seed"])
        assertEquals(130L, stream["type"])
        assertEquals(true, stream["wantsDedicatedSocket"])
        assertEquals(51234L, Bplist.decodeDict(Golden.hex("bplist_event_response"))["eventPort"])
        val r = Bplist.decodeDict(Golden.hex("bplist_stream_response"))
        assertEquals(51235L, ((r["streams"] as List<*>)[0] as Map<*, *>)["dataPort"])
    }

    @Test fun readerParsesAllTypes() {
        val m = Bplist.decodeDict(Golden.hex("bplist_mixed"))
        assertArrayEquals(ByteArray(30) { (it % 3).toByte() }, m["data"] as ByteArray)
        assertEquals(3.25, m["real"])
        assertEquals(-42L, m["neg"])
        assertEquals(7L, m["small"])
        assertEquals(40000L, m["u16"])
        assertEquals(3000000000L, m["u32"])
        assertEquals(Long.MIN_VALUE + 5, m["big"]) // 2^63 + 5, low 64 bits
        assertEquals(false, m["false"])
        val list = m["list"] as List<*>
        assertEquals(1L, list[0])
        assertEquals("two", list[1])
        assertEquals(3.0, list[2])
        assertEquals(listOf(true), list[3])
        assertEquals("Wohnzimmer äöü ☃", m["unicode"])
        assertEquals("x".repeat(300), m["long"])
        assertEquals("two", m["dup"])
    }

    @Test fun roundTripsOwnOutput() {
        val v = mapOf(
            "a" to listOf(1, 2L, -3, 1.5, "ü", ByteArray(20) { it.toByte() }, false),
            "b" to mapOf("x" to "x".repeat(40)),
            "c" to Long.MAX_VALUE,
        )
        val back = Bplist.decodeDict(Bplist.encode(v))
        val a = back["a"] as List<*>
        assertEquals(listOf(1L, 2L, -3L, 1.5, "ü"), a.subList(0, 5))
        assertArrayEquals(ByteArray(20) { it.toByte() }, a[5] as ByteArray)
        assertEquals(false, a[6])
        assertEquals(mapOf("x" to "x".repeat(40)), back["b"])
        assertEquals(Long.MAX_VALUE, back["c"])
    }

    @Test(expected = BplistException::class)
    fun rejectsGarbage() {
        Bplist.decode("bplist00garbage".toByteArray())
    }
}
