package com.fearmikey.hearthremote.core.hap

import java.io.ByteArrayOutputStream

/** HAP TLV8 tags used by pair-setup / pair-verify. */
object TlvTag {
    const val METHOD = 0x00
    const val IDENTIFIER = 0x01
    const val SALT = 0x02
    const val PUBLIC_KEY = 0x03
    const val PROOF = 0x04
    const val ENCRYPTED_DATA = 0x05
    const val STATE = 0x06
    const val ERROR = 0x07
    const val BACK_OFF = 0x08
    const val SIGNATURE = 0x0A
    const val NAME = 0x11
    const val FLAGS = 0x13
}

/**
 * TLV8 codec. Values over 255 bytes are split into consecutive chunks with the same tag; [decode]
 * joins consecutive chunks back together. Entries keep insertion order.
 */
object Tlv8 {
    fun encode(entries: List<Pair<Int, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((tag, value) in entries) {
            if (value.isEmpty()) {
                out.write(tag); out.write(0); continue
            }
            var pos = 0
            while (pos < value.size) {
                val n = minOf(255, value.size - pos)
                out.write(tag); out.write(n); out.write(value, pos, n)
                pos += n
            }
        }
        return out.toByteArray()
    }

    fun encode(vararg entries: Pair<Int, ByteArray>): ByteArray = encode(entries.toList())

    fun decode(data: ByteArray): Map<Int, ByteArray> {
        val result = LinkedHashMap<Int, ByteArray>()
        var pos = 0
        var lastTag = -1
        while (pos + 2 <= data.size) {
            val tag = data[pos].toInt() and 0xFF
            val len = data[pos + 1].toInt() and 0xFF
            require(pos + 2 + len <= data.size) { "truncated TLV8" }
            val value = data.copyOfRange(pos + 2, pos + 2 + len)
            val prev = result[tag]
            result[tag] = if (prev != null && tag == lastTag) prev + value else value
            lastTag = tag
            pos += 2 + len
        }
        return result
    }

    fun byte(v: Int): ByteArray = byteArrayOf(v.toByte())
}
