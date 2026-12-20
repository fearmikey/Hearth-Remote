package com.fearmikey.hearthremote.core.companion

import com.fearmikey.hearthremote.core.crypto.SessionCipher
import com.fearmikey.hearthremote.core.hap.PairingException
import com.fearmikey.hearthremote.core.hap.Tlv8
import com.fearmikey.hearthremote.core.hap.TlvTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/** The TV answered a request with an error (`_em`), or sent something we can't use. */
class CompanionException(message: String) : IOException(message)

/**
 * One TCP connection to a Companion endpoint. All methods block: call them on Dispatchers.IO.
 * Writes are serialized (the session cipher's nonce counter must follow wire order).
 */
internal class CompanionConnection private constructor(private val socket: Socket) : Closeable {
    private val input: InputStream = BufferedInputStream(socket.getInputStream())
    private val output: OutputStream = socket.getOutputStream()
    private val writeLock = Any()

    @Volatile private var cipher: SessionCipher? = null

    @Volatile var closed = false
        private set

    fun enableEncryption(outKey: ByteArray, inKey: ByteArray) {
        cipher = SessionCipher(outKey, inKey, SessionCipher.NonceStyle.LE12)
    }

    fun setReadTimeout(ms: Int) {
        socket.soTimeout = ms
    }

    fun send(type: Int, payload: ByteArray) {
        synchronized(writeLock) {
            output.write(CompanionFrames.encode(type, payload, cipher))
            output.flush()
        }
    }

    fun sendOpack(type: Int, message: Map<String, Any?>) = send(type, Opack.encode(message))

    /** Next frame, or null when the peer closed the connection. Only one reader at a time. */
    fun read(): Frame? = CompanionFrames.read(input, cipher)

    /**
     * Sends a pair-setup/verify frame and waits for the device's answer, which always comes
     * back as PS_Next / PV_Next. Returns the TLV8 bytes in `_pd`; throws on a TLV error.
     */
    fun exchangeAuth(type: Int, message: Map<String, Any?>, step: String): ByteArray {
        sendOpack(type, message)
        val expected = if (type == FrameType.PS_START || type == FrameType.PS_NEXT) FrameType.PS_NEXT else FrameType.PV_NEXT
        while (true) {
            val frame = read() ?: throw IOException("$step: connection closed by the device")
            if (frame.type != expected) continue
            val reply = Opack.decode(frame.payload) as? Map<*, *> ?: throw PairingException("$step: unexpected reply")
            val pd = reply["_pd"] as? ByteArray ?: throw PairingException("$step: no pairing data in reply")
            val tlv = Tlv8.decode(pd)
            tlv[TlvTag.ERROR]?.let { err ->
                val code = err.firstOrNull()?.toInt()?.and(0xFF) ?: 1
                val msg = when (code) {
                    2 -> "authentication failed (wrong PIN?)"
                    3 -> "device asks to wait before retrying"
                    4 -> "device has too many pairings"
                    5 -> "too many failed attempts"
                    6 -> "device unavailable for pairing"
                    7 -> "device busy"
                    else -> "error $code"
                }
                throw PairingException("$step: $msg", code)
            }
            return pd
        }
    }

    /** Half-close: our pending frames are delivered and the peer sees EOF. */
    fun shutdownOutput() {
        try {
            socket.shutdownOutput()
        } catch (_: IOException) {
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            socket.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 5000
        const val AUTH_TIMEOUT_MS = 10_000

        suspend fun open(host: String, port: Int): CompanionConnection = withContext(Dispatchers.IO) {
            val s = Socket()
            try {
                s.tcpNoDelay = true
                s.keepAlive = true
                s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                s.soTimeout = AUTH_TIMEOUT_MS
                CompanionConnection(s)
            } catch (e: IOException) {
                try { s.close() } catch (_: IOException) {}
                throw e
            }
        }
    }
}
