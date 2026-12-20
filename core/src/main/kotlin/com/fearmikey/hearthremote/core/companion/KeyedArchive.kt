package com.fearmikey.hearthremote.core.companion

import com.fearmikey.hearthremote.core.api.KeyboardState
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.IdentityHashMap

/** A keyed-archiver object reference (binary plist UID). */
data class PlistUid(val value: Long)

/**
 * Minimal binary property list (bplist00) codec for the NSKeyedArchiver payloads the RTI
 * (text input) service exchanges. Values: null, Boolean, Int/Long, Double, String, ByteArray,
 * [PlistUid], List<*>, Map<String, *> (insertion order kept).
 *
 * The writer lays out objects like CPython's plistlib (depth-first, dictionary keys before
 * values, scalars deduplicated, containers and UIDs never), so its output matches pyatv's
 * pre-encoded payloads byte for byte.
 */
object BinaryPlist {
    class PlistException(message: String) : Exception(message)

    fun encode(root: Any?): ByteArray = Writer().write(root)

    fun decode(data: ByteArray): Any? = Reader(data).read()

    private class Writer {
        private val objects = ArrayList<Any?>()
        private val scalarRefs = HashMap<Any, Int>()
        private val identityRefs = IdentityHashMap<Any, Int>()

        private fun scalarKey(v: Any?): Any? = when (v) {
            is String -> "s" to v
            is ByteArray -> "b" to v.toList()
            is Boolean -> "z" to v
            is Int -> "i" to v.toLong()
            is Long -> "i" to v
            is Double -> "d" to v
            else -> null
        }

        private fun flatten(v: Any?) {
            val key = if (v == null) "null" else scalarKey(v)
            if (key != null) {
                if (scalarRefs.containsKey(key)) return
                scalarRefs[key] = objects.size
            } else {
                if (identityRefs.containsKey(v)) return
                identityRefs[v!!] = objects.size
            }
            objects.add(v)
            when (v) {
                is Map<*, *> -> {
                    v.keys.forEach { require(it is String) { "plist keys must be strings" }; flatten(it) }
                    v.values.forEach { flatten(it) }
                }
                is List<*> -> v.forEach { flatten(it) }
            }
        }

        private fun ref(v: Any?): Int {
            val key = if (v == null) "null" else scalarKey(v)
            return if (key != null) scalarRefs.getValue(key) else identityRefs.getValue(v!!)
        }

        fun write(root: Any?): ByteArray {
            flatten(root)
            val refSize = countToSize(objects.size.toLong())
            val out = ByteArrayOutputStream()
            out.write("bplist00".toByteArray())
            val offsets = LongArray(objects.size)
            objects.forEachIndexed { i, v ->
                offsets[i] = out.size().toLong()
                writeObject(out, v, refSize)
            }
            val tableOffset = out.size().toLong()
            val offsetSize = countToSize(tableOffset)
            offsets.forEach { out.write(be(it, offsetSize)) }
            out.write(ByteArray(6))
            out.write(offsetSize)
            out.write(refSize)
            out.write(be(objects.size.toLong(), 8))
            out.write(be(ref(root).toLong(), 8))
            out.write(be(tableOffset, 8))
            return out.toByteArray()
        }

        private fun writeObject(out: ByteArrayOutputStream, v: Any?, refSize: Int) {
            when (v) {
                null -> out.write(0x00)
                false -> out.write(0x08)
                true -> out.write(0x09)
                is Int, is Long -> {
                    val n = (v as Number).toLong()
                    when {
                        n < 0 -> { out.write(0x13); out.write(be(n, 8)) }
                        n < 1L shl 8 -> { out.write(0x10); out.write(be(n, 1)) }
                        n < 1L shl 16 -> { out.write(0x11); out.write(be(n, 2)) }
                        n < 1L shl 32 -> { out.write(0x12); out.write(be(n, 4)) }
                        else -> { out.write(0x13); out.write(be(n, 8)) }
                    }
                }
                is Double -> { out.write(0x23); out.write(ByteBuffer.allocate(8).putDouble(v).array()) }
                is ByteArray -> { writeSize(out, 0x40, v.size); out.write(v) }
                is String -> {
                    if (v.all { it.code < 128 }) {
                        writeSize(out, 0x50, v.length); out.write(v.toByteArray(Charsets.US_ASCII))
                    } else {
                        val b = v.toByteArray(Charsets.UTF_16BE)
                        writeSize(out, 0x60, b.size / 2); out.write(b)
                    }
                }
                is PlistUid -> when {
                    v.value < 1L shl 8 -> { out.write(0x80); out.write(be(v.value, 1)) }
                    v.value < 1L shl 16 -> { out.write(0x81); out.write(be(v.value, 2)) }
                    v.value < 1L shl 32 -> { out.write(0x83); out.write(be(v.value, 4)) }
                    else -> { out.write(0x87); out.write(be(v.value, 8)) }
                }
                is List<*> -> {
                    writeSize(out, 0xA0, v.size)
                    v.forEach { out.write(be(ref(it).toLong(), refSize)) }
                }
                is Map<*, *> -> {
                    writeSize(out, 0xD0, v.size)
                    v.keys.forEach { out.write(be(ref(it).toLong(), refSize)) }
                    v.values.forEach { out.write(be(ref(it).toLong(), refSize)) }
                }
                else -> throw IllegalArgumentException("can't encode ${v::class.java.name} in a plist")
            }
        }

        private fun writeSize(out: ByteArrayOutputStream, token: Int, size: Int) {
            when {
                size < 15 -> out.write(token or size)
                size < 1 shl 8 -> { out.write(token or 0xF); out.write(0x10); out.write(be(size.toLong(), 1)) }
                size < 1 shl 16 -> { out.write(token or 0xF); out.write(0x11); out.write(be(size.toLong(), 2)) }
                else -> { out.write(token or 0xF); out.write(0x12); out.write(be(size.toLong(), 4)) }
            }
        }
    }

    private class Reader(private val data: ByteArray) {
        private var offsets = LongArray(0)
        private var refSize = 1
        private val cache = HashMap<Int, Any?>()
        private var depth = 0

        fun read(): Any? {
            if (data.size < 40 || String(data, 0, 8, Charsets.US_ASCII) != "bplist00") throw PlistException("not a binary plist")
            val t = data.size - 32
            val offsetSize = data[t + 6].toInt() and 0xFF
            refSize = data[t + 7].toInt() and 0xFF
            val count = uint(t + 8, 8)
            val top = uint(t + 16, 8)
            val tableOffset = uint(t + 24, 8)
            if (count < 0 || count > data.size || tableOffset < 0 || tableOffset + count * offsetSize > t) {
                throw PlistException("corrupt plist trailer")
            }
            offsets = LongArray(count.toInt()) { uint((tableOffset + it * offsetSize).toInt(), offsetSize) }
            return obj(top.toInt())
        }

        private fun uint(pos: Int, n: Int): Long {
            if (pos < 0 || pos + n > data.size) throw PlistException("truncated plist")
            var v = 0L
            for (i in 0 until n) v = (v shl 8) or (data[pos + i].toLong() and 0xFF)
            return v
        }

        private fun obj(ref: Int): Any? {
            if (ref < 0 || ref >= offsets.size) throw PlistException("bad plist reference $ref")
            if (cache.containsKey(ref)) return cache[ref]
            if (++depth > 64) throw PlistException("plist nested too deeply")
            try {
                val v = parse(offsets[ref].toInt())
                cache[ref] = v
                return v
            } finally {
                depth--
            }
        }

        private fun parse(pos: Int): Any? {
            val marker = uint(pos, 1).toInt()
            val hi = marker shr 4
            val lo = marker and 0xF
            fun sizeAndStart(): Pair<Int, Int> {
                if (lo != 0xF) return lo to pos + 1
                val intMarker = uint(pos + 1, 1).toInt()
                val n = 1 shl (intMarker and 0xF)
                return uint(pos + 2, n).toInt() to pos + 2 + n
            }
            return when (hi) {
                0x0 -> when (marker) {
                    0x00 -> null
                    0x08 -> false
                    0x09 -> true
                    else -> throw PlistException("unsupported plist marker 0x%02x".format(marker))
                }
                0x1 -> uint(pos + 1, 1 shl lo)
                0x2 -> if (lo == 3) java.lang.Double.longBitsToDouble(uint(pos + 1, 8))
                else java.lang.Float.intBitsToFloat(uint(pos + 1, 4).toInt()).toDouble()
                0x3 -> java.lang.Double.longBitsToDouble(uint(pos + 1, 8)) // date: seconds since 2001
                0x4 -> { val (n, s) = sizeAndStart(); slice(s, n) }
                0x5 -> { val (n, s) = sizeAndStart(); String(slice(s, n), Charsets.US_ASCII) }
                0x6 -> { val (n, s) = sizeAndStart(); String(slice(s, n * 2), Charsets.UTF_16BE) }
                0x8 -> PlistUid(uint(pos + 1, lo + 1))
                0xA -> {
                    val (n, s) = sizeAndStart()
                    List(n) { obj(uint(s + it * refSize, refSize).toInt()) }
                }
                0xD -> {
                    val (n, s) = sizeAndStart()
                    val m = LinkedHashMap<String, Any?>()
                    for (i in 0 until n) {
                        val k = obj(uint(s + i * refSize, refSize).toInt()) as? String ?: throw PlistException("non-string plist key")
                        m[k] = obj(uint(s + (n + i) * refSize, refSize).toInt())
                    }
                    m
                }
                else -> throw PlistException("unsupported plist marker 0x%02x".format(marker))
            }
        }

        private fun slice(start: Int, n: Int): ByteArray {
            if (n < 0 || start + n > data.size) throw PlistException("truncated plist")
            return data.copyOfRange(start, start + n)
        }
    }

    private fun countToSize(count: Long): Int = when {
        count < 1L shl 8 -> 1
        count < 1L shl 16 -> 2
        count < 1L shl 32 -> 4
        else -> 8
    }

    private fun be(v: Long, n: Int): ByteArray = ByteArray(n) { i -> (v ushr (8 * (n - 1 - i))).toByte() }
}

/** NSKeyedArchiver payloads for the RTI text input service, plus a small property reader. */
object KeyedArchive {
    private fun classInfo(name: String) = linkedMapOf("\$classname" to name, "\$classes" to listOf(name, "NSObject"))

    private fun archive(objects: List<Any?>) = BinaryPlist.encode(
        linkedMapOf(
            "\$version" to 100000,
            "\$archiver" to "RTIKeyedArchiver",
            "\$top" to linkedMapOf("textOperations" to PlistUid(1)),
            "\$objects" to objects,
        ),
    )

    /** RTITextOperations that clears the focused field (textToAssert = ""). */
    fun clearTextPayload(sessionUuid: ByteArray): ByteArray = archive(
        listOf(
            "\$null",
            linkedMapOf(
                "\$class" to PlistUid(7),
                "targetSessionUUID" to PlistUid(5),
                "keyboardOutput" to PlistUid(2),
                "textToAssert" to PlistUid(4),
            ),
            linkedMapOf("\$class" to PlistUid(3)),
            classInfo("TIKeyboardOutput"),
            "",
            linkedMapOf("NS.uuidbytes" to sessionUuid, "\$class" to PlistUid(6)),
            classInfo("NSUUID"),
            classInfo("RTITextOperations"),
        ),
    )

    /** RTITextOperations that inserts [text] at the cursor of the focused field. */
    fun inputTextPayload(sessionUuid: ByteArray, text: String): ByteArray = archive(
        listOf(
            "\$null",
            linkedMapOf(
                "keyboardOutput" to PlistUid(2),
                "\$class" to PlistUid(7),
                "targetSessionUUID" to PlistUid(5),
            ),
            linkedMapOf("insertionText" to PlistUid(3), "\$class" to PlistUid(4)),
            text,
            classInfo("TIKeyboardOutput"),
            linkedMapOf("NS.uuidbytes" to sessionUuid, "\$class" to PlistUid(6)),
            classInfo("NSUUID"),
            classInfo("RTITextOperations"),
        ),
    )

    /**
     * Follows [path] from `$top`, resolving UIDs into `$objects` at each step. Returns null when a
     * key is missing or the archive is malformed.
     */
    fun readProperty(archive: ByteArray, vararg path: String): Any? = try {
        val root = BinaryPlist.decode(archive) as? Map<*, *>
        val objects = root?.get("\$objects") as? List<*>
        var element: Any? = root?.get("\$top")
        for (key in path) {
            element = (element as? Map<*, *>)?.get(key) ?: return null
            if (element is PlistUid) element = objects?.getOrNull(element.value.toInt())
        }
        element
    } catch (e: BinaryPlist.PlistException) {
        null
    }

    /** Session UUID and current text of a `_tiD` archive from _tiStart / _tiStarted. */
    fun textInputSession(tiD: ByteArray): Pair<ByteArray?, String?> =
        (readProperty(tiD, "sessionUUID") as? ByteArray) to
            (readProperty(tiD, "documentState", "docSt", "contextBeforeInput") as? String)
}

/** Keyboard state from RTI content: focused when `_tiD` is present, text from the archive. */
internal fun textInputState(content: Map<*, *>?): KeyboardState {
    val tiD = content?.get("_tiD") as? ByteArray ?: return KeyboardState(focused = false)
    return KeyboardState(focused = true, text = KeyedArchive.textInputSession(tiD).second)
}
