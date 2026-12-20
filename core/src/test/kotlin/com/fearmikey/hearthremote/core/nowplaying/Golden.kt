package com.fearmikey.hearthremote.core.nowplaying

import com.fearmikey.hearthremote.core.crypto.hexToBytes

/**
 * Golden vectors printed by tools/fakeatv/golden_vectors.py with pyatv's own classes
 * (protobuf, plistlib, HAPSession, DataStreamChannel, opack, http formatting).
 */
object Golden {
    private val values: Map<String, String> by lazy {
        val text = Golden::class.java.getResource("/golden/nowplaying_vectors.txt")!!.readText()
        text.lines().filter { it.contains('=') }.associate { it.substringBefore('=') to it.substringAfter('=') }
    }

    fun hex(name: String): ByteArray = (values[name] ?: error("missing vector $name")).hexToBytes()
    fun str(name: String): String = values[name] ?: error("missing vector $name")
}
