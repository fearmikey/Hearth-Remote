package com.fearmikey.hearthremote.core.airplay

import com.fearmikey.hearthremote.core.mrp.ProtoWriter
import com.fearmikey.hearthremote.core.mrp.readVarint
import java.nio.ByteBuffer

/**
 * AirPlay 2 data-stream framing (pyatv/protocols/airplay/channels.py, DataHeader): a 32-byte
 * big-endian header `size u32 | messageType 12s | command 4s | seqno u64 | padding u32` (size
 * includes the header), then the payload. Requests are `sync` + `comm` with a binary plist payload
 * `{"params": {"data": <varint-length-prefixed protobufs>}}`; every `sync` gets an empty `rply`
 * with the same seqno.
 */
object DataStream {
    const val HEADER_LENGTH = 32

    class Message(
        val messageType: ByteArray,
        val command: ByteArray,
        val seqno: Long,
        val padding: Int,
        val payload: ByteArray,
    ) {
        val isSync: Boolean get() = startsWith(messageType, "sync")
        val isReply: Boolean get() = startsWith(messageType, "rply")
        override fun toString(): String =
            "DataStream(${String(messageType).trimEnd('\u0000')}/${String(command).trimEnd('\u0000')}, seq=$seqno, ${payload.size} bytes)"
    }

    private fun startsWith(b: ByteArray, s: String) = b.size >= s.length && s.indices.all { b[it] == s[it].code.toByte() }

    private fun padded(s: String, n: Int): ByteArray = s.toByteArray(Charsets.US_ASCII).copyOf(n)

    fun encode(m: Message): ByteArray {
        val bb = ByteBuffer.allocate(HEADER_LENGTH + m.payload.size)
        bb.putInt(HEADER_LENGTH + m.payload.size)
        bb.put(m.messageType.copyOf(12))
        bb.put(m.command.copyOf(4))
        bb.putLong(m.seqno)
        bb.putInt(m.padding)
        bb.put(m.payload)
        return bb.array()
    }

    fun reply(seqno: Long): ByteArray = encode(Message(padded("rply", 12), ByteArray(4), seqno, 0, ByteArray(0)))

    fun syncWithProtobufs(seqno: Long, protobufs: List<ByteArray>): ByteArray {
        val payload = Bplist.encode(mapOf("params" to mapOf("data" to encodeProtobufs(protobufs))))
        return encode(Message(padded("sync", 12), padded("comm", 4), seqno, 0, payload))
    }

    /** Parses and consumes one complete message from [buf], or null when more data is needed. */
    fun decode(buf: ByteBuf): Message? {
        if (buf.size < HEADER_LENGTH) return null
        val h = ByteBuffer.wrap(buf.copy(0, HEADER_LENGTH))
        val size = h.int.toLong() and 0xFFFFFFFFL
        if (size < HEADER_LENGTH) throw IllegalStateException("bad data stream frame size $size")
        if (buf.size < size) return null
        val type = ByteArray(12).also { h.get(it) }
        val cmd = ByteArray(4).also { h.get(it) }
        val seq = h.long
        val pad = h.int
        buf.consume(HEADER_LENGTH)
        val payload = buf.take((size - HEADER_LENGTH).toInt())
        return Message(type, cmd, seq, pad, payload)
    }

    fun encodeProtobufs(messages: List<ByteArray>): ByteArray =
        bytesOf(*messages.flatMap { listOf(ProtoWriter.varintBytes(it.size.toLong()), it) }.toTypedArray())

    /**
     * Splits the `data` blob into protobuf messages. Like pyatv, a blob starting with 0x08 (the tag
     * of ProtocolMessage.type) is taken as one message without length prefix (seen with
     * ConfigureConnectionMessage).
     */
    fun decodeProtobufs(data: ByteArray): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        var pos = 0
        while (pos < data.size) {
            if (data[pos].toInt() == 0x08) {
                out += data.copyOfRange(pos, data.size)
                break
            }
            val (len, n) = readVarint(data, pos) ?: break
            pos += n
            if (len < 0 || pos + len > data.size) break
            out += data.copyOfRange(pos, pos + len.toInt())
            pos += len.toInt()
        }
        return out
    }

    /** Extracts the protobuf blob from a `sync` payload, or null if it carries something else. */
    fun protobufData(payload: ByteArray): ByteArray? {
        if (payload.isEmpty() || !Bplist.isBplist(payload)) return null
        val dict = try {
            Bplist.decodeDict(payload)
        } catch (_: BplistException) {
            return null
        }
        val params = dict["params"] as? Map<*, *> ?: return null
        return params["data"] as? ByteArray
    }
}
