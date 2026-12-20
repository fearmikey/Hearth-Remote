package com.fearmikey.hearthremote.core.companion

import com.fearmikey.hearthremote.core.api.TouchPhase
import com.fearmikey.hearthremote.core.crypto.hexToBytes
import com.fearmikey.hearthremote.core.crypto.toHex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Golden bytes from pyatv's opack.pack (pyatv/support/opack.py), see golden_companion.py in the report. */
class OpackTest {
    private class Golden(val value: Any?, val hex: String)

    private val golden = linkedMapOf(
        "null" to Golden(null, "04"),
        "true" to Golden(true, "01"),
        "false" to Golden(false, "02"),
        "int0" to Golden(0, "08"),
        "int39" to Golden(0x27, "2f"),
        "int40" to Golden(0x28, "3028"),
        "int255" to Golden(0xFF, "30ff"),
        "int256" to Golden(0x100, "310001"),
        "int65535" to Golden(0xFFFF, "31ffff"),
        "int65536" to Golden(0x10000, "3200000100"),
        "int32max" to Golden(0xFFFFFFFFL, "32ffffffff"),
        "int64" to Golden(0x100000000L, "330000000001000000"),
        "sized1" to Golden(Opack.SizedInt(5, 1), "3005"),
        "sized2" to Golden(Opack.SizedInt(5, 2), "310500"),
        "sized4" to Golden(Opack.SizedInt(5, 4), "3205000000"),
        "sized8" to Golden(Opack.SizedInt(5, 8), "330500000000000000"),
        "double" to Golden(1.5, "36000000000000f83f"),
        "doubleNeg" to Golden(-10.0, "3600000000000024c0"),
        "strEmpty" to Golden("", "40"),
        "str32" to Golden("a".repeat(32), "606161616161616161616161616161616161616161616161616161616161616161"),
        "str33" to Golden("b".repeat(33), "6121626262626262626262626262626262626262626262626262626262626262626262"),
        "str300" to Golden("c".repeat(300), "622c01636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363636363"),
        "strUtf8" to Golden("h\u00e9llo \u2603", "4a68c3a96c6c6f20e29883"),
        "bytesEmpty" to Golden(ByteArray(0), "70"),
        "bytes32" to Golden(ByteArray(32) { it.toByte() }, "90000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"),
        "bytes33" to Golden(ByteArray(33) { it.toByte() }, "9121000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20"),
        "bytes300" to Golden(ByteArray(300) { 7 }, "922c01070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707070707"),
        "uuid" to Golden(UUID.fromString("12345678-1234-5678-9abc-def012345678"), "0512345678123456789abcdef012345678"),
        "list" to Golden(listOf(1, "a", false), "d309416102"),
        "list15" to Golden((0 until 15).toList(), "df08090a0b0c0d0e0f1011121314151603"),
        "dictEmpty" to Golden(emptyMap<String, Any?>(), "e0"),
        "dict" to Golden(linkedMapOf("_i" to "_hidC", "_t" to 2, "_c" to linkedMapOf("_hBtS" to 1, "_hidC" to 6), "_x" to 12345), "e4425f69455f68696443425f740a425f63e2455f6842745309a10e425f78313930"),
        "dict15" to Golden((0 until 15).associate { "k$it" to it }, "ef426b3008426b3109426b320a426b330b426b340c426b350d426b360e426b370f426b3810426b3911436b313012436b313113436b313214436b313315436b31341603"),
        "refs" to Golden(linkedMapOf("name" to "Living Room", "other" to "Living Room", "list" to listOf("Living Room", byteArrayOf(1, 2), byteArrayOf(1, 2))), "e3446e616d654b4c6976696e6720526f6f6d456f74686572a1446c697374d3a1720102a4"),
        "nested" to Golden(linkedMapOf("a" to listOf(linkedMapOf("b" to "xyz"), "xyz")), "e14161d2e141624378797aa2"),
        "systemInfo" to Golden(CompanionMessages.request("_systemInfo", CompanionMessages.systemInfo("Hearth Remote", "CLIENT-ID".toByteArray(), "cafecafecafe", "FF:70:79:61:74:76"), 100), "e4425f694b5f73797374656d496e666f425f740a425f63ea435f626608435f6366310002455f636c466c3080a04c636166656361666563616665465f696473494479434c49454e542d4944465f70756249445146463a37303a37393a36313a37343a3736435f7366310001435f7376463137302e3138456d6f64656c4a6950686f6e6531302c36446e616d654d4865617274682052656d6f7465425f783064"),
        "touch" to Golden(CompanionMessages.event("_hidT", CompanionMessages.touchEvent(123456789, 500, 1200, TouchPhase.MOVE), 7), "e4425f69455f68696454425f7409425f63e5435f6e733215cd5b07445f74466709435f637831f401445f7450680b435f637931e803425f780f"),
        "touchStart" to Golden(CompanionMessages.touchStart(), "e3475f686569676874360000000000408f40445f74466c08465f7769647468a1"),
        "name" to Golden(Opack.decode(companionNameTlv("Hearth Remote (Pixel 9)").second), "e1446e616d65574865617274682052656d6f74652028506978656c203929"),
    )

    @Test fun encodeMatchesPyatv() {
        for ((name, g) in golden) {
            assertEquals(name, g.hex, Opack.encode(g.value).toHex())
        }
    }

    @Test fun decodeRoundTripsGoldenBytes() {
        for ((name, g) in golden) {
            val decoded = Opack.decode(g.hex.hexToBytes())
            assertEquals(name, g.hex, Opack.encode(normalizeSized(g.value, decoded)).toHex())
        }
    }

    /** Decoded ints are plain Longs; re-apply explicit widths so re-encoding is comparable. */
    private fun normalizeSized(original: Any?, decoded: Any?): Any? =
        if (original is Opack.SizedInt) Opack.SizedInt(decoded as Long, original.size) else decoded

    @Test fun decodesTypedValues() {
        val m = Opack.decode(golden.getValue("refs").hex.hexToBytes()) as Map<*, *>
        assertEquals("Living Room", m["other"])
        val list = m["list"] as List<*>
        assertEquals("Living Room", list[0])
        assertArrayEquals(byteArrayOf(1, 2), list[2] as ByteArray)
        val d = Opack.decode(golden.getValue("dict").hex.hexToBytes()) as Map<*, *>
        assertEquals(2L, d["_t"])
        assertEquals(12345L, d["_x"])
        assertEquals(6L, (d["_c"] as Map<*, *>)["_hidC"])
        assertEquals(UUID.fromString("12345678-1234-5678-9abc-def012345678"), Opack.decode(golden.getValue("uuid").hex.hexToBytes()))
        assertEquals(-10.0, Opack.decode(golden.getValue("doubleNeg").hex.hexToBytes()))
        assertEquals("h\u00e9llo \u2603", Opack.decode(golden.getValue("strUtf8").hex.hexToBytes()))
        assertEquals(0xFFFFFFFFL, Opack.decode("32ffffffff".hexToBytes()))
    }

    @Test fun decodesFloat32AndExtendedReferences() {
        assertEquals(1.5, Opack.decode("350000c03f".hexToBytes()))
        // 0xC1 + 1-byte index: build a list with 40 distinct strings and refer to the 34th.
        val items = (0 until 40).map { "s$it" }
        val enc = Opack.encode(items + "s33")
        assertTrue(enc.toHex().endsWith("c12103"))
        assertEquals(items + "s33", Opack.decode(enc))
    }

    @Test fun endlessContainersTerminateWith03() {
        val m = (0 until 20).associate { "k$it" to it.toLong() }
        assertEquals(m, Opack.decode(Opack.encode(m)))
    }

    @Test(expected = Opack.OpackException::class)
    fun truncatedDataThrows() {
        Opack.decode("4a6869".hexToBytes())
    }

    @Test(expected = Opack.OpackException::class)
    fun badReferenceThrows() {
        Opack.decode("a5".hexToBytes())
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeIntegersAreRejected() {
        Opack.encode(-1)
    }
}
