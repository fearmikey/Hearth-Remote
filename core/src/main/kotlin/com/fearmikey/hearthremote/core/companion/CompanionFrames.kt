package com.fearmikey.hearthremote.core.companion

import com.fearmikey.hearthremote.core.crypto.ChaChaPoly
import com.fearmikey.hearthremote.core.crypto.SessionCipher
import java.io.EOFException
import java.io.InputStream

/** Companion link frame types (first header byte). */
object FrameType {
    const val UNKNOWN = 0
    const val NO_OP = 1
    const val PS_START = 3
    const val PS_NEXT = 4
    const val PV_START = 5
    const val PV_NEXT = 6
    const val U_OPACK = 7
    const val E_OPACK = 8
    const val P_OPACK = 9
    const val PA_REQ = 10
    const val PA_RSP = 11
    const val SESSION_START_REQUEST = 16
    const val SESSION_START_RESPONSE = 17
    const val SESSION_DATA = 18
    const val FAMILY_IDENTITY_REQUEST = 32
    const val FAMILY_IDENTITY_RESPONSE = 33
    const val FAMILY_IDENTITY_UPDATE = 34

    val AUTH = setOf(PS_START, PS_NEXT, PV_START, PV_NEXT)
    val OPACK = setOf(U_OPACK, E_OPACK, P_OPACK)
}

class Frame(val type: Int, val payload: ByteArray)

/**
 * Companion framing: a 4-byte header (type byte + 24-bit big-endian payload length) and the payload.
 * After pair-verify every non-empty payload is ChaCha20-Poly1305 sealed (12-byte little-endian
 * counter nonce) with the header as AAD; the header length then includes the 16-byte tag.
 */
object CompanionFrames {
    const val HEADER_LENGTH = 4
    const val MAX_PAYLOAD = 0xFFFFFF

    /** HKDF-SHA512 over the pair-verify shared secret: our output key and the TV's output key. */
    const val ENCRYPTION_SALT = ""
    const val OUTPUT_INFO = "ClientEncrypt-main"
    const val INPUT_INFO = "ServerEncrypt-main"

    fun header(type: Int, length: Int): ByteArray {
        require(length in 0..MAX_PAYLOAD) { "frame payload too large: $length" }
        return byteArrayOf(type.toByte(), (length ushr 16).toByte(), (length ushr 8).toByte(), length.toByte())
    }

    /** Encodes one frame; [cipher] (if set) must be called in send order, so hold the write lock. */
    fun encode(type: Int, payload: ByteArray, cipher: SessionCipher? = null): ByteArray {
        if (cipher == null || payload.isEmpty()) return header(type, payload.size) + payload
        val h = header(type, payload.size + ChaChaPoly.TAG_LENGTH)
        return h + cipher.encrypt(payload, aad = h)
    }

    fun payloadLength(header: ByteArray): Int =
        ((header[1].toInt() and 0xFF) shl 16) or ((header[2].toInt() and 0xFF) shl 8) or (header[3].toInt() and 0xFF)

    /** Decrypts (if needed) the body of a frame read with [header]. */
    fun decodePayload(header: ByteArray, body: ByteArray, cipher: SessionCipher? = null): ByteArray =
        if (cipher == null || body.isEmpty()) body else cipher.decrypt(body, aad = header)

    /** Reads one frame; returns null on a clean end of stream at a frame boundary. */
    fun read(input: InputStream, cipher: SessionCipher? = null): Frame? {
        val header = ByteArray(HEADER_LENGTH)
        val first = readFully(input, header)
        if (first == 0) return null
        if (first < HEADER_LENGTH) throw EOFException("connection closed inside a frame header")
        val body = ByteArray(payloadLength(header))
        if (readFully(input, body) < body.size) throw EOFException("connection closed inside a frame")
        return Frame(header[0].toInt() and 0xFF, decodePayload(header, body, cipher))
    }

    private fun readFully(input: InputStream, buf: ByteArray): Int {
        var pos = 0
        while (pos < buf.size) {
            val n = input.read(buf, pos, buf.size - pos)
            if (n < 0) break
            pos += n
        }
        return pos
    }
}
