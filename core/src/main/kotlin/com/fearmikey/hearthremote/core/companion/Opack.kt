package com.fearmikey.hearthremote.core.companion

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * OPACK, Apple's compact binary serialization used by the Companion link.
 *
 * Kotlin mapping:
 * - null, Boolean, String, ByteArray, UUID, List<*>, Map<*, *> (insertion order kept).
 * - Integers: Int/Long/Short/Byte encode with the smallest size (non-negative only, like pyatv);
 *   [SizedInt] forces a width. Decoded integers are always [Long] (8-byte values wrap to signed).
 * - Double encodes as 0x36 (float64), Float as 0x35 (float32); both decode to [Double].
 * - 0x06 (absolute time) decodes to its raw Long, as pyatv does; it can't be encoded.
 *
 * Back references: the encoder replaces a repeated multi-byte item with a reference to the
 * index of its first occurrence (0xA0+i, or 0xC1..0xC4 + 1..4-byte LE index), tracking items by their
 * encoded bytes; the decoder keeps a table of decoded non-container values (deduplicated by
 * value) that references index into. Both mirror pyatv's opack.pack/unpack, which talk to
 * real Apple TVs.
 */
object Opack {
    /** An integer with an explicit encoded width ([size] = 1, 2, 4 or 8 bytes). */
    data class SizedInt(val value: Long, val size: Int) {
        init {
            require(size in listOf(1, 2, 4, 8)) { "size must be 1, 2, 4 or 8" }
        }
    }

    class OpackException(message: String) : Exception(message)

    fun encode(value: Any?): ByteArray = Encoder().pack(value)

    /** Decodes one value; trailing bytes are ignored. */
    fun decode(data: ByteArray): Any? = Decoder(data).unpack()

    /** Decodes one value and returns it with the number of bytes consumed. */
    fun decodeWithLength(data: ByteArray): Pair<Any?, Int> {
        val d = Decoder(data)
        val v = d.unpack()
        return v to d.pos
    }

    private class Encoder {
        private val objects = ArrayList<ByteArray>()

        fun pack(data: Any?): ByteArray {
            var packed: ByteArray = when (data) {
                null -> byteArrayOf(0x04)
                is Boolean -> byteArrayOf(if (data) 0x01 else 0x02)
                is UUID -> {
                    val bb = ByteBuffer.allocate(17)
                    bb.put(0x05).putLong(data.mostSignificantBits).putLong(data.leastSignificantBits)
                    bb.array()
                }
                is SizedInt -> packInt(data.value, data.size)
                is Int -> packInt(data.toLong(), null)
                is Long -> packInt(data, null)
                is Short -> packInt(data.toLong(), null)
                is Byte -> packInt(data.toLong(), null)
                is Double -> ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN).put(0x36).putDouble(data).array()
                is Float -> ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).put(0x35).putFloat(data).array()
                is String -> sized(data.toByteArray(Charsets.UTF_8), 0x40, 0x20, 0x60, stringStyle = true)
                is ByteArray -> sized(data, 0x70, 0x20, 0x90, stringStyle = false)
                is List<*> -> container(0xD0, data.size) { out -> data.forEach { out.write(pack(it)) } }
                is Array<*> -> pack(data.toList())
                is Map<*, *> -> container(0xE0, data.size) { out ->
                    for ((k, v) in data) {
                        out.write(pack(k)); out.write(pack(v))
                    }
                }
                else -> throw IllegalArgumentException("OPACK can't encode ${data::class.java.name}")
            }
            val index = objects.indexOfFirst { it.contentEquals(packed) }
            if (index >= 0) {
                packed = when {
                    index < 0x21 -> byteArrayOf((0xA0 + index).toByte())
                    index <= 0xFF -> byteArrayOf(0xC1.toByte()) + le(index.toLong(), 1)
                    index <= 0xFFFF -> byteArrayOf(0xC2.toByte()) + le(index.toLong(), 2)
                    index <= 0xFFFFFF -> byteArrayOf(0xC3.toByte()) + le(index.toLong(), 3)
                    else -> byteArrayOf(0xC4.toByte()) + le(index.toLong(), 4)
                }
            } else if (packed.size > 1) {
                objects.add(packed)
            }
            return packed
        }

        private fun packInt(v: Long, size: Int?): ByteArray {
            require(v >= 0 || size == 8) { "OPACK integers must be non-negative (use a Double)" }
            return when {
                size == null && v < 0x28 -> byteArrayOf((v + 8).toByte())
                (size == null && v <= 0xFF) || size == 1 -> byteArrayOf(0x30) + le(v, 1)
                (size == null && v <= 0xFFFF) || size == 2 -> byteArrayOf(0x31) + le(v, 2)
                (size == null && v <= 0xFFFFFFFFL) || size == 4 -> byteArrayOf(0x32) + le(v, 4)
                else -> byteArrayOf(0x33) + le(v, 8)
            }
        }

        /** Strings (0x40 + len up to 0x20, then 0x61..0x64) and data (0x70 + len, then 0x91..0x94). */
        private fun sized(bytes: ByteArray, inlineBase: Int, inlineMax: Int, longBase: Int, stringStyle: Boolean): ByteArray {
            val n = bytes.size.toLong()
            val header = when {
                n <= inlineMax -> byteArrayOf((inlineBase + n).toInt().toByte())
                n <= 0xFF -> byteArrayOf((longBase + 1).toByte()) + le(n, 1)
                n <= 0xFFFF -> byteArrayOf((longBase + 2).toByte()) + le(n, 2)
                stringStyle && n <= 0xFFFFFF -> byteArrayOf((longBase + 3).toByte()) + le(n, 3)
                else -> byteArrayOf((longBase + if (stringStyle) 4 else 3).toByte()) + le(n, 4)
            }
            return header + bytes
        }

        private inline fun container(base: Int, count: Int, body: (ByteArrayOutputStream) -> Unit): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(base + minOf(count, 0xF))
            body(out)
            if (count >= 0xF) out.write(0x03)
            return out.toByteArray()
        }
    }

    private class Decoder(private val data: ByteArray) {
        var pos = 0
        private val objects = ArrayList<Any>()

        private fun u8(): Int {
            if (pos >= data.size) throw OpackException("truncated OPACK data")
            return data[pos++].toInt() and 0xFF
        }

        private fun take(n: Int): ByteArray {
            if (n < 0 || pos + n > data.size) throw OpackException("truncated OPACK data")
            return data.copyOfRange(pos, pos + n).also { pos += n }
        }

        private fun leLong(n: Int): Long {
            val b = take(n)
            var v = 0L
            for (i in n - 1 downTo 0) v = (v shl 8) or (b[i].toLong() and 0xFF)
            return v
        }

        private fun lengthOf(n: Int): Int {
            val v = leLong(n)
            if (v < 0 || v > Int.MAX_VALUE) throw OpackException("OPACK length too large")
            return v.toInt()
        }

        fun unpack(): Any? {
            val t = u8()
            var addToTable = true
            val value: Any? = when {
                t == 0x01 -> { addToTable = false; true }
                t == 0x02 -> { addToTable = false; false }
                t == 0x04 -> { addToTable = false; null }
                t == 0x05 -> {
                    val bb = ByteBuffer.wrap(take(16))
                    UUID(bb.long, bb.long)
                }
                t == 0x06 -> leLong(8)
                t in 0x08..0x2F -> { addToTable = false; (t - 8).toLong() }
                t == 0x35 -> ByteBuffer.wrap(take(4)).order(ByteOrder.LITTLE_ENDIAN).float.toDouble()
                t == 0x36 -> ByteBuffer.wrap(take(8)).order(ByteOrder.LITTLE_ENDIAN).double
                t in 0x30..0x33 -> leLong(1 shl (t and 0xF))
                t in 0x40..0x60 -> String(take(t - 0x40), Charsets.UTF_8)
                t in 0x61..0x64 -> String(take(lengthOf(t and 0xF)), Charsets.UTF_8)
                t in 0x70..0x90 -> take(t - 0x70)
                t in 0x91..0x94 -> take(lengthOf(1 shl ((t and 0xF) - 1)))
                t in 0xA0..0xC0 -> ref(t - 0xA0)
                t in 0xC1..0xC4 -> ref(leLong(t - 0xC0).toInt())
                t and 0xF0 == 0xD0 -> {
                    addToTable = false
                    val count = t and 0xF
                    val out = ArrayList<Any?>()
                    if (count == 0xF) {
                        while (peek() != 0x03) out.add(unpack())
                        pos++
                    } else {
                        repeat(count) { out.add(unpack()) }
                    }
                    out
                }
                t and 0xF0 == 0xE0 -> {
                    addToTable = false
                    val count = t and 0xF
                    val out = LinkedHashMap<Any?, Any?>()
                    if (count == 0xF) {
                        while (peek() != 0x03) {
                            val k = unpack(); out[k] = unpack()
                        }
                        pos++
                    } else {
                        repeat(count) {
                            val k = unpack(); out[k] = unpack()
                        }
                    }
                    out
                }
                else -> throw OpackException("unsupported OPACK type 0x%02x".format(t))
            }
            if (addToTable && value != null && objects.none { same(it, value) }) objects.add(value)
            return value
        }

        private fun peek(): Int {
            if (pos >= data.size) throw OpackException("truncated OPACK data")
            return data[pos].toInt() and 0xFF
        }

        private fun ref(index: Int): Any =
            objects.getOrNull(index) ?: throw OpackException("bad OPACK reference $index")

        /** Value equality as Python's `in` check sees it (numbers compare across int/float). */
        private fun same(a: Any, b: Any): Boolean = when {
            a is ByteArray && b is ByteArray -> a.contentEquals(b)
            a is Number && b is Number -> a.toDouble() == b.toDouble()
            else -> a == b
        }
    }

    private fun le(v: Long, n: Int): ByteArray = ByteArray(n) { i -> (v ushr (8 * i)).toByte() }
}
