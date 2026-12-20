package com.fearmikey.hearthremote.core.airplay

import java.io.ByteArrayOutputStream

/** Malformed or unsupported binary property list. */
class BplistException(message: String) : Exception(message)

/**
 * Minimal binary property list ("bplist00") codec for AirPlay RTSP bodies and data-stream payloads.
 *
 * Kotlin types: Map<String, Any?> (dict), List<Any?> (array), String, Long/Int (integer),
 * Boolean, ByteArray (data), Double/Float (real). Decoding returns Long for integers, Double for
 * reals and dates, LinkedHashMap for dicts.
 *
 * The writer follows CPython's plistlib (which pyatv uses) so the output is byte-identical: dict
 * keys sorted, objects flattened depth-first (dict keys before values), scalars de-duplicated,
 * minimal integer widths, ASCII strings as 0x5_ and others as UTF-16BE 0x6_.
 */
object Bplist {
    private val HEADER = "bplist00".toByteArray()

    fun encode(value: Any): ByteArray = Writer().write(value)

    fun decode(data: ByteArray): Any? = Reader(data).read()

    /** Decodes a plist whose top-level object must be a dict. */
    @Suppress("UNCHECKED_CAST")
    fun decodeDict(data: ByteArray): Map<String, Any?> =
        decode(data) as? Map<String, Any?> ?: throw BplistException("top-level object is not a dict")

    fun isBplist(data: ByteArray): Boolean =
        data.size >= HEADER.size && HEADER.indices.all { data[it] == HEADER[it] }

    private class Writer {
        private val objects = ArrayList<Any>()
        private val scalarRefs = HashMap<Any, Int>()
        private val containerRefs = java.util.IdentityHashMap<Any, Int>()
        private var refSize = 1

        private fun scalarKey(v: Any): Any? = when (v) {
            is String -> "s" to v
            is Boolean -> "b" to v
            is Int, is Long, is Short, is Byte -> "i" to (v as Number).toLong()
            is Double, is Float -> "r" to (v as Number).toDouble()
            is ByteArray -> "d" to v.toList()
            else -> null
        }

        private fun flatten(v: Any) {
            val key = scalarKey(v)
            if (key != null) {
                if (scalarRefs.containsKey(key)) return
                scalarRefs[key] = objects.size
            } else {
                if (containerRefs.containsKey(v)) return
                containerRefs[v] = objects.size
            }
            objects.add(v)
            when (v) {
                is Map<*, *> -> {
                    val entries = sortedEntries(v)
                    entries.forEach { flatten(it.first) }
                    entries.forEach { flatten(it.second) }
                }
                is List<*> -> v.forEach { flatten(it ?: throw BplistException("null in array")) }
                is Array<*> -> throw BplistException("use List, not Array")
                else -> if (key == null) throw BplistException("unsupported type ${v::class.java.name}")
            }
        }

        private fun sortedEntries(m: Map<*, *>): List<Pair<String, Any>> =
            m.entries.map { (k, v) ->
                (k as? String ?: throw BplistException("dict keys must be strings")) to
                    (v ?: throw BplistException("null value for key $k"))
            }.sortedBy { it.first }

        private fun ref(v: Any): Int = scalarKey(v)?.let { scalarRefs[it]!! } ?: containerRefs[v]!!

        fun write(top: Any): ByteArray {
            flatten(top)
            refSize = countToSize(objects.size.toLong())
            val out = ByteArrayOutputStream()
            out.write(HEADER)
            val offsets = LongArray(objects.size)
            objects.forEachIndexed { i, o ->
                offsets[i] = out.size().toLong()
                writeObject(out, o)
            }
            val tableOffset = out.size().toLong()
            val offsetSize = countToSize(tableOffset)
            offsets.forEach { writeUInt(out, it, offsetSize) }
            out.write(ByteArray(6))
            out.write(offsetSize)
            out.write(refSize)
            writeUInt(out, objects.size.toLong(), 8)
            writeUInt(out, ref(top).toLong(), 8)
            writeUInt(out, tableOffset, 8)
            return out.toByteArray()
        }

        private fun writeObject(out: ByteArrayOutputStream, v: Any) {
            when (v) {
                is Boolean -> out.write(if (v) 0x09 else 0x08)
                is Int, is Long, is Short, is Byte -> writeInt(out, (v as Number).toLong())
                is Double, is Float -> {
                    out.write(0x23)
                    writeUInt(out, java.lang.Double.doubleToRawLongBits((v as Number).toDouble()), 8)
                }
                is ByteArray -> { writeSize(out, 0x40, v.size.toLong()); out.write(v) }
                is String -> {
                    if (v.all { it.code < 0x80 }) {
                        writeSize(out, 0x50, v.length.toLong()); out.write(v.toByteArray(Charsets.US_ASCII))
                    } else {
                        val b = v.toByteArray(Charsets.UTF_16BE)
                        writeSize(out, 0x60, (b.size / 2).toLong()); out.write(b)
                    }
                }
                is List<*> -> {
                    writeSize(out, 0xA0, v.size.toLong())
                    v.forEach { writeUInt(out, ref(it!!).toLong(), refSize) }
                }
                is Map<*, *> -> {
                    val entries = sortedEntries(v)
                    writeSize(out, 0xD0, entries.size.toLong())
                    entries.forEach { writeUInt(out, ref(it.first).toLong(), refSize) }
                    entries.forEach { writeUInt(out, ref(it.second).toLong(), refSize) }
                }
                else -> throw BplistException("unsupported type ${v::class.java.name}")
            }
        }

        private fun writeInt(out: ByteArrayOutputStream, v: Long) {
            when {
                v < 0 -> { out.write(0x13); writeUInt(out, v, 8) }
                v < (1L shl 8) -> { out.write(0x10); writeUInt(out, v, 1) }
                v < (1L shl 16) -> { out.write(0x11); writeUInt(out, v, 2) }
                v < (1L shl 32) -> { out.write(0x12); writeUInt(out, v, 4) }
                else -> { out.write(0x13); writeUInt(out, v, 8) }
            }
        }

        private fun writeSize(out: ByteArrayOutputStream, token: Int, size: Long) {
            if (size < 15) {
                out.write(token or size.toInt())
            } else {
                out.write(token or 0xF)
                writeInt(out, size)
            }
        }

        private fun countToSize(count: Long): Int = when {
            count < (1L shl 8) -> 1
            count < (1L shl 16) -> 2
            count < (1L shl 32) -> 4
            else -> 8
        }

        private fun writeUInt(out: ByteArrayOutputStream, v: Long, size: Int) {
            for (i in size - 1 downTo 0) out.write((v ushr (8 * i)).toInt() and 0xFF)
        }
    }

    private class Reader(private val data: ByteArray) {
        private var offsetSize = 0
        private var refSize = 0
        private var numObjects = 0
        private var tableOffset = 0
        private var depth = 0

        fun read(): Any? {
            if (!isBplist(data) || data.size < HEADER.size + 32) throw BplistException("not a bplist00")
            val t = data.size - 32
            offsetSize = data[t + 6].toInt() and 0xFF
            refSize = data[t + 7].toInt() and 0xFF
            numObjects = uint(t + 8, 8).toInt()
            val top = uint(t + 16, 8).toInt()
            tableOffset = uint(t + 24, 8).toInt()
            if (offsetSize !in 1..8 || refSize !in 1..8 || numObjects < 0 || tableOffset < 0 ||
                tableOffset.toLong() + numObjects.toLong() * offsetSize > t
            ) {
                throw BplistException("bad trailer")
            }
            return obj(top)
        }

        private fun uint(pos: Int, size: Int): Long {
            if (pos < 0 || pos + size > data.size) throw BplistException("truncated")
            var v = 0L
            for (i in 0 until size) v = (v shl 8) or (data[pos + i].toLong() and 0xFF)
            return v
        }

        private fun obj(ref: Int): Any? {
            if (ref !in 0 until numObjects) throw BplistException("bad object ref $ref")
            if (++depth > 64) throw BplistException("nesting too deep")
            try {
                val pos = uint(tableOffset + ref * offsetSize, offsetSize).toInt()
                val marker = data[pos].toInt() and 0xFF
                val hi = marker ushr 4
                val lo = marker and 0xF
                return when (hi) {
                    0x0 -> when (marker) {
                        0x00 -> null
                        0x08 -> false
                        0x09 -> true
                        else -> throw BplistException("unsupported marker 0x%02x".format(marker))
                    }
                    0x1 -> {
                        val n = 1 shl lo
                        when (n) {
                            1, 2, 4 -> uint(pos + 1, n)
                            8 -> uint(pos + 1, 8) // signed 64-bit
                            16 -> uint(pos + 9, 8) // 128-bit: keep the low 64 bits
                            else -> throw BplistException("bad int size $n")
                        }
                    }
                    0x2 -> when (lo) {
                        2 -> java.lang.Float.intBitsToFloat(uint(pos + 1, 4).toInt()).toDouble()
                        3 -> java.lang.Double.longBitsToDouble(uint(pos + 1, 8))
                        else -> throw BplistException("bad real size")
                    }
                    0x3 -> java.lang.Double.longBitsToDouble(uint(pos + 1, 8)) // date: seconds since 2001
                    0x4 -> { val (len, start) = size(pos, lo); slice(start, len) }
                    0x5 -> { val (len, start) = size(pos, lo); String(slice(start, len), Charsets.US_ASCII) }
                    0x6 -> { val (len, start) = size(pos, lo); String(slice(start, len * 2), Charsets.UTF_16BE) }
                    0x7 -> { val (len, start) = size(pos, lo); String(slice(start, len), Charsets.UTF_8) }
                    0x8 -> uint(pos + 1, lo + 1) // UID
                    0xA, 0xC -> {
                        val (len, start) = size(pos, lo)
                        List(len) { obj(uint(start + it * refSize, refSize).toInt()) }
                    }
                    0xD -> {
                        val (len, start) = size(pos, lo)
                        val m = LinkedHashMap<String, Any?>()
                        for (i in 0 until len) {
                            val k = obj(uint(start + i * refSize, refSize).toInt()) as? String
                                ?: throw BplistException("non-string dict key")
                            m[k] = obj(uint(start + (len + i) * refSize, refSize).toInt())
                        }
                        m
                    }
                    else -> throw BplistException("unsupported marker 0x%02x".format(marker))
                }
            } finally {
                depth--
            }
        }

        /** Returns (count, offset of the payload). */
        private fun size(pos: Int, lo: Int): Pair<Int, Int> {
            if (lo != 0xF) return lo to pos + 1
            val m = data[pos + 1].toInt() and 0xFF
            if (m ushr 4 != 0x1) throw BplistException("bad size marker")
            val n = 1 shl (m and 0xF)
            val len = uint(pos + 2, n)
            if (len < 0 || len > data.size) throw BplistException("bad length")
            return len.toInt() to pos + 2 + n
        }

        private fun slice(start: Int, len: Int): ByteArray {
            if (start < 0 || len < 0 || start + len > data.size) throw BplistException("truncated")
            return data.copyOfRange(start, start + len)
        }
    }
}
