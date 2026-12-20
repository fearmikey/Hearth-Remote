package com.fearmikey.hearthremote.core.companion

import com.fearmikey.hearthremote.core.crypto.hexToBytes
import com.fearmikey.hearthremote.core.crypto.toHex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Golden payloads from pyatv's plist_payloads/rti_text_operations.py (CPython plistlib). */
class KeyedArchiveTest {
    private val uuid = "0123456789abcdef".toByteArray()
    private val clear = "62706c6973743030d4010203040506070a582476657273696f6e592461726368697665725424746f7058246f626a65637473" +
            "12000186a05f10105254494b657965644172636869766572d108095e746578744f7065726174696f6e738001a80b0c15171d" +
            "1e222555246e756c6cd40d0e0f10111213145624636c6173735f101174617267657453657373696f6e555549445e6b657962" +
            "6f6172644f75747075745c74657874546f4173736572748007800580028004d10d168003d218191a1b5a24636c6173736e61" +
            "6d655824636c61737365735f101054494b6579626f6172644f7574707574a21a1c584e534f626a65637450d21f0d20215c4e" +
            "532e7575696462797465734f1010303132333435363738396162636465668006d218192324564e5355554944a2231cd21819" +
            "26275f1011525449546578744f7065726174696f6e73a2261c00080011001a0024002900320037004a004d005c005e006700" +
            "6d0076007d009100a000ad00af00b100b300b500b800ba00bf00ca00d300e600e900f200f300f801050118011a011f012601" +
            "29012e01420000000000000201000000000000002800000000000000000000000000000145"
    private val input = "62706c6973743030d4010203040506070a582476657273696f6e592461726368697665725424746f7058246f626a65637473" +
            "12000186a05f10105254494b657965644172636869766572d108095e746578744f7065726174696f6e738001a80b0c131718" +
            "1e222555246e756c6cd30d0e0f1011125e6b6579626f6172644f75747075745624636c6173735f1011746172676574536573" +
            "73696f6e55554944800280078005d2140e15165d696e73657274696f6e54657874800380045568656c6c6fd2191a1b1c5a24" +
            "636c6173736e616d655824636c61737365735f101054494b6579626f6172644f7574707574a21b1d584e534f626a656374d2" +
            "1f0e20215c4e532e7575696462797465734f1010303132333435363738396162636465668006d2191a2324564e5355554944" +
            "a2231dd2191a26275f1011525449546578744f7065726174696f6e73a2261d00080011001a0024002900320037004a004d00" +
            "5c005e0067006d00740083008a009e00a000a200a400a900b700b900bb00c100c600d100da00ed00f000f900fe010b011e01" +
            "200125012c012f01340148000000000000020100000000000000280000000000000000000000000000014b"
    private val inputUnicode = "62706c6973743030d4010203040506070a582476657273696f6e592461726368697665725424746f7058246f626a65637473" +
            "12000186a05f10105254494b657965644172636869766572d108095e746578744f7065726174696f6e738001a80b0c131718" +
            "1e222555246e756c6cd30d0e0f1011125e6b6579626f6172644f75747075745624636c6173735f1011746172676574536573" +
            "73696f6e55554944800280078005d2140e15165d696e73657274696f6e546578748003800464006800e900202603d2191a1b" +
            "1c5a24636c6173736e616d655824636c61737365735f101054494b6579626f6172644f7574707574a21b1d584e534f626a65" +
            "6374d21f0e20215c4e532e7575696462797465734f1010303132333435363738396162636465668006d2191a2324564e5355" +
            "554944a2231dd2191a26275f1011525449546578744f7065726174696f6e73a2261d00080011001a0024002900320037004a" +
            "004d005c005e0067006d00740083008a009e00a000a200a400a900b700b900bb00c400c900d400dd00f000f300fc0101010e" +
            "012101230128012f01320137014b000000000000020100000000000000280000000000000000000000000000014e"

    @Test fun clearPayloadMatchesPyatv() = assertEquals(clear, KeyedArchive.clearTextPayload(uuid).toHex())

    @Test fun inputPayloadMatchesPyatv() = assertEquals(input, KeyedArchive.inputTextPayload(uuid, "hello").toHex())

    @Test fun unicodeInputUsesUtf16() =
        assertEquals(inputUnicode, KeyedArchive.inputTextPayload(uuid, "h\u00e9 \u2603").toHex())

    @Test fun readsPropertiesThroughUids() {
        val p = clear.hexToBytes()
        assertArrayEquals(uuid, KeyedArchive.readProperty(p, "textOperations", "targetSessionUUID", "NS.uuidbytes") as ByteArray)
        assertEquals("", KeyedArchive.readProperty(p, "textOperations", "textToAssert"))
        assertNull(KeyedArchive.readProperty(p, "textOperations", "keyboardOutput", "insertionText"))
        assertEquals("h\u00e9 \u2603", KeyedArchive.readProperty(inputUnicode.hexToBytes(), "textOperations", "keyboardOutput", "insertionText"))
    }

    @Test fun readsTextInputSession() {
        val (session, text) = KeyedArchive.textInputSession(KeyedArchiveTestData.FAKE_TI_D.hexToBytes())
        assertArrayEquals(uuid, session)
        assertEquals("Fake Companion Keyboard Text", text)
        val state = textInputState(mapOf("_tiD" to KeyedArchiveTestData.FAKE_TI_D.hexToBytes()))
        assertTrue(state.focused)
        assertEquals("Fake Companion Keyboard Text", state.text)
        assertEquals(false, textInputState(emptyMap<String, Any?>()).focused)
    }

    @Test fun garbageIsNotAnArchive() {
        assertNull(KeyedArchive.readProperty("00112233".hexToBytes(), "x"))
    }

    @Test fun plistRoundTrip() {
        val v = linkedMapOf("a" to 1L, "b" to listOf("x", 2.5, true, null), "c" to byteArrayOf(9), "u" to PlistUid(300), "big" to 70000L)
        val back = BinaryPlist.decode(BinaryPlist.encode(v)) as Map<*, *>
        assertEquals(1L, back["a"])
        assertEquals(listOf("x", 2.5, true, null), back["b"])
        assertArrayEquals(byteArrayOf(9), back["c"] as ByteArray)
        assertEquals(PlistUid(300), back["u"])
        assertEquals(70000L, back["big"])
    }
}

/** `_tiD` archive as pyatv's fake Companion device builds it (plistlib). */
internal object KeyedArchiveTestData {
    const val FAKE_TI_D = "62706c6973743030d2010203085424746f7058246f626a65637473d2040506075b73657373696f6e555549445d646f63756d" +
            "656e74537461746580018002a5090a0b0e1155246e756c6c4f101030313233343536373839616263646566d10c0d55646f63" +
            "53748003d10f105f1012636f6e746578744265666f7265496e70757480045f101c46616b6520436f6d70616e696f6e204b65" +
            "79626f6172642054657874080d121b202c3a3c3e444a5d6066686b8082000000000000010100000000000000120000000000" +
            "00000000000000000000a1"
}
