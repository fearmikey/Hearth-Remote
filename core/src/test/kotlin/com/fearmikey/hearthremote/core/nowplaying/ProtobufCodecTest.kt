package com.fearmikey.hearthremote.core.nowplaying

import com.fearmikey.hearthremote.core.crypto.toHex
import com.fearmikey.hearthremote.core.mrp.ProtoMessage
import com.fearmikey.hearthremote.core.mrp.ProtoWriter
import com.fearmikey.hearthremote.core.mrp.ProtobufException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtobufCodecTest {
    @Test fun varints() {
        assertEquals("00", ProtoWriter.varintBytes(0).toHex())
        assertEquals("7f", ProtoWriter.varintBytes(127).toHex())
        assertEquals("ac02", ProtoWriter.varintBytes(300).toHex())
        assertEquals("ffffffffffffffffff01", ProtoWriter.varintBytes(-1).toHex())
        assertEquals("08ac02", ProtoWriter().varint(1, 300).toByteArray().toHex())
    }

    @Test fun negativeInt32MatchesProtobuf() {
        // PlaybackQueueRequestMessage(location=-5, artworkWidth=-1.0) serialized by protobuf.
        val golden = Golden.hex("pb_negative_location")
        val ours = ProtoWriter().int(1, -5).double(4, -1.0).toByteArray()
        assertArrayEquals(golden, ours)
        val m = ProtoMessage.parse(golden)
        assertEquals(-5, m.int(1))
        assertEquals(-1.0, m.double(4)!!, 0.0)
    }

    @Test fun fixedAndNested() {
        val bytes = ProtoWriter()
            .fixed32(2, 0x01020304)
            .fixed64(3, 0x0102030405060708L)
            .float(4, 1.5f)
            .message(5) { string(1, "inner"); bool(2, true) }
            .string(6, "Ünï")
            .toByteArray()
        val m = ProtoMessage.parse(bytes)
        assertEquals(0x01020304L, m.long(2))
        assertEquals(0x0102030405060708L, m.long(3))
        assertEquals(1.5f, m.float(4)!!, 0f)
        assertEquals("inner", m.message(5)!!.string(1))
        assertEquals(true, m.message(5)!!.bool(2))
        assertEquals("Ünï", m.string(6))
        assertNull(m.message(7))
    }

    @Test fun skipsUnknownFieldsAndGroups() {
        // field 9 start group { field 1 varint 5, field 2 len "x" } end group, then field 3 = 7
        val bytes = byteArrayOf(
            0x4B, 0x08, 0x05, 0x12, 0x01, 'x'.code.toByte(), 0x4C,
            0x18, 0x07,
            0x25, 1, 2, 3, 4, // field 4 fixed32
            0x29, 1, 2, 3, 4, 5, 6, 7, 8, // field 5 fixed64
        )
        val m = ProtoMessage.parse(bytes)
        assertEquals(7, m.int(3))
        assertFalse(m.has(9))
        assertTrue(m.has(4) && m.has(5))
    }

    @Test fun lastScalarWinsAndMessagesMerge() {
        val bytes = ProtoWriter()
            .int(1, 1)
            .message(2) { string(1, "a"); int(2, 1) }
            .int(1, 2)
            .message(2) { int(2, 9) }
            .toByteArray()
        val m = ProtoMessage.parse(bytes)
        assertEquals(2, m.int(1))
        val merged = m.message(2)!!
        assertEquals("a", merged.string(1))
        assertEquals(9, merged.int(2))
        assertEquals(2, m.messages(2).size)
    }

    @Test(expected = ProtobufException::class)
    fun truncatedLengthThrows() {
        ProtoMessage.parse(byteArrayOf(0x0A, 0x05, 1, 2))
    }
}
