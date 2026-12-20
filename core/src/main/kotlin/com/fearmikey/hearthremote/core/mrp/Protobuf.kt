package com.fearmikey.hearthremote.core.mrp

import java.io.ByteArrayOutputStream

/** Malformed protobuf input. */
class ProtobufException(message: String) : Exception(message)

/**
 * Minimal protobuf (proto2) wire-format writer. Callers write fields in ascending field-number
 * order to get the same bytes as the reference implementation (which serializes that way).
 */
class ProtoWriter {
    private val out = ByteArrayOutputStream()

    private fun tag(field: Int, wireType: Int) = rawVarint(((field.toLong()) shl 3) or wireType.toLong())

    fun rawVarint(value: Long): ProtoWriter {
        var v = value
        while (true) {
            if (v and 0x7FL.inv() == 0L) {
                out.write(v.toInt()); return this
            }
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
    }

    /** int32/int64/uint32/uint64/enum. Negative int32 values are sign-extended to 10 bytes, as protobuf does. */
    fun varint(field: Int, value: Long): ProtoWriter { tag(field, WIRE_VARINT); return rawVarint(value) }
    fun int(field: Int, value: Int): ProtoWriter = varint(field, value.toLong())
    fun bool(field: Int, value: Boolean): ProtoWriter = varint(field, if (value) 1 else 0)

    fun fixed64(field: Int, bits: Long): ProtoWriter {
        tag(field, WIRE_I64)
        for (i in 0 until 8) out.write((bits ushr (8 * i)).toInt() and 0xFF)
        return this
    }

    fun fixed32(field: Int, bits: Int): ProtoWriter {
        tag(field, WIRE_I32)
        for (i in 0 until 4) out.write((bits ushr (8 * i)) and 0xFF)
        return this
    }

    fun double(field: Int, value: Double): ProtoWriter = fixed64(field, java.lang.Double.doubleToRawLongBits(value))
    fun float(field: Int, value: Float): ProtoWriter = fixed32(field, java.lang.Float.floatToRawIntBits(value))

    fun bytes(field: Int, value: ByteArray): ProtoWriter {
        tag(field, WIRE_LEN); rawVarint(value.size.toLong()); out.write(value); return this
    }

    fun string(field: Int, value: String): ProtoWriter = bytes(field, value.toByteArray(Charsets.UTF_8))
    fun message(field: Int, value: ProtoWriter): ProtoWriter = bytes(field, value.toByteArray())
    fun message(field: Int, build: ProtoWriter.() -> Unit): ProtoWriter = message(field, ProtoWriter().apply(build))

    fun toByteArray(): ByteArray = out.toByteArray()

    companion object {
        const val WIRE_VARINT = 0
        const val WIRE_I64 = 1
        const val WIRE_LEN = 2
        const val WIRE_START_GROUP = 3
        const val WIRE_END_GROUP = 4
        const val WIRE_I32 = 5

        fun varintBytes(value: Long): ByteArray = ProtoWriter().rawVarint(value).toByteArray()
    }
}

/**
 * A decoded protobuf message: every field occurrence by number, unknown fields included (and
 * simply never asked for). Varint/fixed values are kept as Long bits, length-delimited as bytes.
 * Accessors follow proto2 semantics: the last occurrence of a scalar wins, embedded messages that
 * occur several times are merged (by concatenating their bytes before parsing).
 */
class ProtoMessage private constructor(private val fields: Map<Int, List<Any>>) {
    fun has(field: Int): Boolean = fields.containsKey(field)

    private fun last(field: Int): Any? = fields[field]?.lastOrNull()

    fun long(field: Int): Long? = last(field) as? Long
    fun int(field: Int): Int? = long(field)?.toInt()
    fun bool(field: Int): Boolean? = long(field)?.let { it != 0L }
    fun double(field: Int): Double? = long(field)?.let { java.lang.Double.longBitsToDouble(it) }
    fun float(field: Int): Float? = long(field)?.let { java.lang.Float.intBitsToFloat(it.toInt()) }
    fun bytes(field: Int): ByteArray? = last(field) as? ByteArray
    fun string(field: Int): String? = bytes(field)?.toString(Charsets.UTF_8)

    /** Embedded message (merged across occurrences), or null when absent. */
    fun message(field: Int): ProtoMessage? = rawMessage(field)?.let { parse(it) }

    /** Raw bytes of an embedded message, merged across occurrences. */
    fun rawMessage(field: Int): ByteArray? {
        val list = fields[field] ?: return null
        val parts = list.filterIsInstance<ByteArray>()
        if (parts.isEmpty()) return null
        if (parts.size == 1) return parts[0]
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }

    /** Repeated embedded messages, in wire order. */
    fun messages(field: Int): List<ProtoMessage> = rawMessages(field).map { parse(it) }

    fun rawMessages(field: Int): List<ByteArray> = fields[field]?.filterIsInstance<ByteArray>() ?: emptyList()

    val fieldNumbers: Set<Int> get() = fields.keys

    companion object {
        fun parse(data: ByteArray): ProtoMessage {
            val fields = LinkedHashMap<Int, MutableList<Any>>()
            val r = Reader(data)
            while (!r.atEnd()) {
                val key = r.varint()
                val field = (key ushr 3).toInt()
                val wire = (key and 7).toInt()
                if (field <= 0) throw ProtobufException("invalid field number $field")
                val value: Any? = when (wire) {
                    ProtoWriter.WIRE_VARINT -> r.varint()
                    ProtoWriter.WIRE_I64 -> r.fixed(8)
                    ProtoWriter.WIRE_I32 -> r.fixed(4)
                    ProtoWriter.WIRE_LEN -> r.bytes(r.varint())
                    ProtoWriter.WIRE_START_GROUP -> { r.skipGroup(field); null }
                    else -> throw ProtobufException("unsupported wire type $wire")
                }
                if (value != null) fields.getOrPut(field) { mutableListOf() }.add(value)
            }
            return ProtoMessage(fields)
        }
    }

    private class Reader(private val data: ByteArray) {
        var pos = 0
        fun atEnd() = pos >= data.size

        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                if (pos >= data.size) throw ProtobufException("truncated varint")
                val b = data[pos++].toInt() and 0xFF
                if (shift < 64) result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift >= 70) throw ProtobufException("varint too long")
            }
        }

        fun fixed(n: Int): Long {
            if (pos + n > data.size) throw ProtobufException("truncated fixed$n")
            var v = 0L
            for (i in 0 until n) v = v or ((data[pos + i].toLong() and 0xFF) shl (8 * i))
            pos += n
            return v
        }

        fun bytes(len: Long): ByteArray {
            if (len < 0 || pos + len > data.size) throw ProtobufException("truncated length-delimited field")
            val out = data.copyOfRange(pos, pos + len.toInt())
            pos += len.toInt()
            return out
        }

        fun skipGroup(field: Int) {
            while (true) {
                if (atEnd()) throw ProtobufException("unterminated group $field")
                val key = varint()
                val f = (key ushr 3).toInt()
                when ((key and 7).toInt()) {
                    ProtoWriter.WIRE_VARINT -> varint()
                    ProtoWriter.WIRE_I64 -> fixed(8)
                    ProtoWriter.WIRE_I32 -> fixed(4)
                    ProtoWriter.WIRE_LEN -> bytes(varint())
                    ProtoWriter.WIRE_START_GROUP -> skipGroup(f)
                    ProtoWriter.WIRE_END_GROUP -> if (f == field) return else throw ProtobufException("mismatched end group")
                    else -> throw ProtobufException("unsupported wire type in group")
                }
            }
        }
    }
}

/** Reads one varint at [offset]; returns value and number of bytes consumed, or null when incomplete. */
internal fun readVarint(data: ByteArray, offset: Int): Pair<Long, Int>? {
    var result = 0L
    var shift = 0
    var pos = offset
    while (pos < data.size) {
        val b = data[pos++].toInt() and 0xFF
        result = result or ((b and 0x7F).toLong() shl shift)
        if (b and 0x80 == 0) return result to (pos - offset)
        shift += 7
        if (shift > 63) throw ProtobufException("varint too long")
    }
    return null
}
