package com.fearmikey.hearthremote.core.airplay

import com.fearmikey.hearthremote.core.crypto.SessionCipher
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * HAP transport encryption (pyatv/auth/hap_session.py HAPSession): plaintext is cut into blocks of
 * at most 1024 bytes; each block goes out as `LE16 length || ChaCha20-Poly1305(block, aad = length)`
 * with nonce = 4 zero bytes + LE64 counter (SessionCipher HAP8), separate counters per direction.
 */
class HapFraming(outKey: ByteArray, inKey: ByteArray) {
    private val cipher = SessionCipher(outKey, inKey, SessionCipher.NonceStyle.HAP8)
    private val pending = ByteBuf()

    @Synchronized
    fun encrypt(plain: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(plain.size + (plain.size / FRAME_LENGTH + 1) * 18)
        var pos = 0
        while (pos < plain.size) {
            val n = minOf(FRAME_LENGTH, plain.size - pos)
            val aad = byteArrayOf((n and 0xFF).toByte(), (n ushr 8).toByte())
            out.write(aad)
            out.write(cipher.encrypt(plain.copyOfRange(pos, pos + n), aad))
            pos += n
        }
        return out.toByteArray()
    }

    /** Feeds received bytes; returns all plaintext of the blocks completed so far (maybe empty). */
    fun decrypt(chunk: ByteArray, len: Int = chunk.size): ByteArray {
        pending.append(chunk, 0, len)
        val out = ByteArrayOutputStream()
        while (pending.size >= 2) {
            val blockLen = pending.peek(0) or (pending.peek(1) shl 8)
            if (pending.size < 2 + blockLen + TAG_LENGTH) break
            val aad = pending.take(2)
            out.write(cipher.decrypt(pending.take(blockLen + TAG_LENGTH), aad))
        }
        return out.toByteArray()
    }

    companion object {
        const val FRAME_LENGTH = 1024
        const val TAG_LENGTH = 16
    }
}

/**
 * Blocking TCP socket with optional HAP encryption. Writes are serialized; reads are expected from
 * one reader at a time. [close] unblocks a blocked reader.
 */
class HapSocket private constructor(private val socket: Socket) : Closeable {
    private val input: InputStream = socket.getInputStream()
    private val output: OutputStream = socket.getOutputStream()
    private val writeLock = Any()
    private val readBuffer = ByteArray(16 * 1024)

    @Volatile
    var framing: HapFraming? = null

    val localAddress: String get() = socket.localAddress.hostAddress.substringBefore('%')
    val remoteAddress: String get() = socket.inetAddress.hostAddress.substringBefore('%')

    var readTimeoutMs: Int
        get() = socket.soTimeout
        set(v) { socket.soTimeout = v }

    fun write(plain: ByteArray) {
        synchronized(writeLock) {
            val f = framing
            output.write(f?.encrypt(plain) ?: plain)
            output.flush()
        }
    }

    /** Reads the next chunk and returns its plaintext (possibly empty mid-frame), or null on EOF. */
    fun read(): ByteArray? {
        val n = input.read(readBuffer)
        if (n < 0) return null
        val f = framing
        return f?.decrypt(readBuffer, n) ?: readBuffer.copyOf(n)
    }

    val isClosed: Boolean get() = socket.isClosed

    override fun close() {
        try {
            socket.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        fun connect(host: String, port: Int, connectTimeoutMs: Int = 10_000, readTimeoutMs: Int = 10_000): HapSocket {
            val s = Socket()
            try {
                s.tcpNoDelay = true
                s.keepAlive = true
                s.connect(InetSocketAddress(host, port), connectTimeoutMs)
                s.soTimeout = readTimeoutMs
            } catch (e: Exception) {
                try { s.close() } catch (_: IOException) {}
                throw e
            }
            return HapSocket(s)
        }
    }
}
