package com.fearmikey.hearthremote.core.nowplaying

import com.fearmikey.hearthremote.core.airplay.AirPlayHttpConnection
import com.fearmikey.hearthremote.core.airplay.AirPlayPairing
import com.fearmikey.hearthremote.core.airplay.Ap2Session
import com.fearmikey.hearthremote.core.airplay.ByteBuf
import com.fearmikey.hearthremote.core.airplay.DataStream
import com.fearmikey.hearthremote.core.airplay.HapFraming
import com.fearmikey.hearthremote.core.airplay.HttpCodec
import com.fearmikey.hearthremote.core.crypto.Hkdf
import com.fearmikey.hearthremote.core.crypto.toHex
import com.fearmikey.hearthremote.core.mrp.Mrp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** HAP framing, channel keys, data-stream frames, HTTP/RTSP formatting and parsing vs pyatv. */
class AirPlayTransportTest {
    private val k1 = ByteArray(32) { 1 }
    private val k2 = ByteArray(32) { 2 }
    private val plain = ByteArray(2100) { (it % 251).toByte() }

    @Test fun hapFramingMatchesHapSession() {
        val f = HapFraming(k1, k2)
        val ours = f.encrypt(plain) + f.encrypt("second".toByteArray())
        assertEquals(Golden.hex("hap_frames").toHex(), ours.toHex())
        // 2100 bytes -> 1024 + 1024 + 52: three frames, each LE16 length + data + 16-byte tag
        assertEquals((2 + 16) * 3 + 2100 + (2 + 16 + 6), ours.size)
    }

    @Test fun hapFramingDecryptsInPieces() {
        val wire = Golden.hex("hap_frames")
        val receiver = HapFraming(k2, k1) // peer: our in key is their out key
        val out = java.io.ByteArrayOutputStream()
        var pos = 0
        val sizes = intArrayOf(1, 1, 7, 500, 1100, 3, 900)
        var i = 0
        while (pos < wire.size) {
            val n = minOf(sizes[i++ % sizes.size], wire.size - pos)
            out.write(receiver.decrypt(wire.copyOfRange(pos, pos + n)))
            pos += n
        }
        assertArrayEquals(plain + "second".toByteArray(), out.toByteArray())
    }

    @Test fun channelKeyStringsMatchPyatv() {
        val shared = ByteArray(32) { it.toByte() }
        fun k(salt: String, info: String) = Hkdf.sha512(shared, salt, info).toHex()
        val c = AirPlayHttpConnection
        val s = Ap2Session
        assertEquals(Golden.str("key_control_write"), k(c.CONTROL_SALT, c.CONTROL_OUTPUT_INFO))
        assertEquals(Golden.str("key_control_read"), k(c.CONTROL_SALT, c.CONTROL_INPUT_INFO))
        assertEquals(Golden.str("key_events_write"), k(s.EVENTS_SALT, s.EVENTS_WRITE_INFO))
        assertEquals(Golden.str("key_events_read"), k(s.EVENTS_SALT, s.EVENTS_READ_INFO))
        val salt = s.DATASTREAM_SALT + 1234567890123456789L
        assertEquals(Golden.str("key_ds_output"), k(salt, s.DATASTREAM_OUTPUT_INFO))
        assertEquals(Golden.str("key_ds_input"), k(salt, s.DATASTREAM_INPUT_INFO))
    }

    @Test fun dataStreamFramesMatchPyatv() {
        val pb = Mrp.setConnectionState(envelopeUid = "UID-1")
        assertEquals(Golden.str("ds_sync_frame"), DataStream.syncWithProtobufs(0x123456789L, listOf(pb)).toHex())
        assertEquals(Golden.str("ds_reply_frame"), DataStream.reply(0x123456789L).toHex())
    }

    @Test fun dataStreamDecode() {
        val buf = ByteBuf()
        val frame = Golden.hex("ds_sync_frame")
        val reply = Golden.hex("ds_reply_frame")
        buf.append(frame, 0, 20)
        assertNull(DataStream.decode(buf))
        buf.append(frame, 20, frame.size - 20)
        buf.append(reply)
        val m = DataStream.decode(buf)!!
        assertTrue(m.isSync)
        assertEquals(0x123456789L, m.seqno)
        val pbs = DataStream.decodeProtobufs(DataStream.protobufData(m.payload)!!)
        assertEquals(1, pbs.size)
        assertArrayEquals(Mrp.setConnectionState(envelopeUid = "UID-1"), pbs[0])
        val r = DataStream.decode(buf)!!
        assertTrue(r.isReply)
        assertEquals(0, r.payload.size)
        assertNull(DataStream.protobufData(r.payload))
        assertEquals(0, buf.size)
    }

    @Test fun unprefixedProtobufBlob() {
        val pb = Mrp.setConnectionState()
        assertEquals(1, DataStream.decodeProtobufs(pb).size) // starts with 0x08: taken whole
        val two = DataStream.encodeProtobufs(listOf(pb, pb))
        assertEquals(2, DataStream.decodeProtobufs(two).size)
    }

    @Test fun pairingRequestMatchesPyatv() {
        val req = HttpCodec.formatRequest(
            "POST", "/pair-verify", "HTTP/1.1",
            headers = AirPlayHttpConnection.PAIRING_HEADERS, body = byteArrayOf(6, 1, 1),
        )
        assertEquals(Golden.str("http_pair_verify"), req.toHex())
    }

    @Test fun rtspRequestMatchesPyatv() {
        val req = HttpCodec.formatRequest(
            "POST", "/feedback", "RTSP/1.0", userAgent = "AirPlay/550.10",
            headers = listOf("CSeq" to "3", "DACP-ID" to "ABCDEF", "Active-Remote" to "12345", "Client-Instance" to "ABCDEF"),
        )
        assertEquals(Golden.str("rtsp_feedback"), req.toHex())
    }

    @Test fun eventReplyMatchesPyatv() {
        val resp = HttpCodec.formatResponse(
            "RTSP", "1.0", 200, "OK",
            listOf("Content-Length" to "0", "Audio-Latency" to "0", "CSeq" to "7"),
            serverName = "pyatv-www/0.18.0",
        )
        assertEquals(Golden.str("event_reply"), resp.toHex())
    }

    @Test fun parsesResponsesIncrementally() {
        val body = "bplist-ish".toByteArray()
        val wire = "RTSP/1.0 200 OK\r\nContent-Length: ${body.size}\r\nCSeq: 1\r\ncontent-type: application/x-apple-binary-plist\r\n\r\n".toByteArray() +
            body + "RTSP/1.0 470 Connection Authorization Required\r\nCSeq: 2\r\n\r\n".toByteArray()
        val buf = ByteBuf()
        buf.append(wire, 0, 30)
        assertNull(HttpCodec.parseResponse(buf))
        buf.append(wire, 30, wire.size - 30 - 5)
        val r1 = HttpCodec.parseResponse(buf)!!
        assertEquals(200, r1.code)
        assertEquals("application/x-apple-binary-plist", r1.headers["Content-Type"])
        assertArrayEquals(body, r1.body)
        assertNull(HttpCodec.parseResponse(buf))
        buf.append(wire, wire.size - 5, 5)
        val r2 = HttpCodec.parseResponse(buf)!!
        assertEquals(470, r2.code)
        assertEquals("Connection Authorization Required", r2.message)
        assertEquals("2", r2.headers["cseq"])
        assertEquals(0, buf.size)
    }

    @Test fun parsesEventRequest() {
        val body = "{}".toByteArray()
        val buf = ByteBuf()
        buf.append("POST /command RTSP/1.0\r\nCSeq: 9\r\nContent-Length: 2\r\nServer: AirTunes/700\r\n\r\n".toByteArray() + body)
        val req = HttpCodec.parseRequest(buf)!!
        assertEquals("POST", req.method)
        assertEquals("/command", req.path)
        assertEquals("RTSP", req.protocol)
        assertEquals("1.0", req.version)
        assertEquals("9", req.headers["CSeq"])
        assertArrayEquals(body, req.body)
    }

    @Test fun opackNameMatchesPyatv() {
        assertEquals(Golden.str("opack_name"), AirPlayPairing.opackName("Hearth Remote (Pixel 9)").toHex())
    }
}
