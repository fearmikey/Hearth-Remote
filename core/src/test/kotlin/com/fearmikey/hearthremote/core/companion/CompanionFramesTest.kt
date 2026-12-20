package com.fearmikey.hearthremote.core.companion

import com.fearmikey.hearthremote.core.crypto.Hkdf
import com.fearmikey.hearthremote.core.crypto.SessionCipher
import com.fearmikey.hearthremote.core.crypto.hexToBytes
import com.fearmikey.hearthremote.core.crypto.toHex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.EOFException

/** Golden frames from pyatv's Chacha20Cipher(nonce_length=12) with the header as AAD. */
class CompanionFramesTest {
    private val key = ByteArray(32) { it.toByte() }
    private val frame1 = "0800002ffcfa1d58e8b9ceb877221e3edb490c789b53b6aa89ef2f0fe559f250754d7c8a4dfb61a1e56d2f94bbd6ca7105b108"
    private val frame2 = "0800002f707d248781bcf443131891ac19359f04425ab58745bbad6e9fe1f91b48d91be351073c6d3eecbcc399002dec133eb6"
    private fun hid(down: Boolean, xid: Long) = CompanionMessages.request("_hidC", CompanionMessages.hid(HidCommand.SELECT, down), xid)

    @Test fun plainHeaderIsTypePlus24BitLength() {
        assertEquals("03000102", CompanionFrames.header(FrameType.PS_START, 258).toHex())
        val f = CompanionFrames.encode(FrameType.PS_START, byteArrayOf(1, 2, 3))
        assertEquals("03000003010203", f.toHex())
    }

    @Test fun encryptedFramesMatchPyatv() {
        val c = SessionCipher(key, key, SessionCipher.NonceStyle.LE12)
        assertEquals(frame1, CompanionFrames.encode(FrameType.E_OPACK, Opack.encode(hid(true, 1)), c).toHex())
        assertEquals(frame2, CompanionFrames.encode(FrameType.E_OPACK, Opack.encode(hid(false, 2)), c).toHex())
    }

    @Test fun readsAndDecryptsFrames() {
        val c = SessionCipher(key, key, SessionCipher.NonceStyle.LE12)
        val input = ByteArrayInputStream((frame1 + frame2).hexToBytes())
        val a = CompanionFrames.read(input, c)!!
        assertEquals(FrameType.E_OPACK, a.type)
        assertEquals(1L, ((Opack.decode(a.payload) as Map<*, *>)["_c"] as Map<*, *>)["_hBtS"])
        val b = CompanionFrames.read(input, c)!!
        assertEquals(2L, ((Opack.decode(b.payload) as Map<*, *>)["_c"] as Map<*, *>)["_hBtS"])
        assertNull(CompanionFrames.read(input, c))
    }

    @Test fun emptyPayloadIsNeverEncrypted() {
        val c = SessionCipher(key, key, SessionCipher.NonceStyle.LE12)
        assertEquals("01000000", CompanionFrames.encode(FrameType.NO_OP, ByteArray(0), c).toHex())
        val f = CompanionFrames.read(ByteArrayInputStream("01000000".hexToBytes()), c)!!
        assertEquals(0, f.payload.size)
    }

    @Test(expected = EOFException::class)
    fun truncatedFrameThrows() {
        CompanionFrames.read(ByteArrayInputStream("0800000a0102".hexToBytes()))
    }

    @Test fun sessionKeysMatchPyatv() {
        val shared = ByteArray(32) { it.toByte() }
        assertEquals("9f8aa265911271e6d6e90daf564d82b5913d4b760373afbd6c03e675af681f8d",
            Hkdf.sha512(shared, CompanionFrames.ENCRYPTION_SALT, CompanionFrames.OUTPUT_INFO).toHex())
        assertEquals("df91c3c41e8d3901f7c525e250cb59237271d5a0202cdd8dd8bd3a4ade77bfe8",
            Hkdf.sha512(shared, CompanionFrames.ENCRYPTION_SALT, CompanionFrames.INPUT_INFO).toHex())
    }
}
