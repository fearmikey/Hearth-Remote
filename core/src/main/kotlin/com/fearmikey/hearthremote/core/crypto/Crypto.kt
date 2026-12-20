package com.fearmikey.hearthremote.core.crypto

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Thrown when a MAC check, signature or proof fails. */
class CryptoException(message: String) : Exception(message)

internal val secureRandom = SecureRandom()

fun randomBytes(n: Int): ByteArray = ByteArray(n).also { secureRandom.nextBytes(it) }

/** HKDF (RFC 5869) with SHA-512, as used by HAP pairing and the Companion/AirPlay session keys. */
object Hkdf {
    fun sha512(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int = 32): ByteArray {
        val mac = Mac.getInstance("HmacSHA512")
        mac.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(64) else salt, "HmacSHA512"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA512"))
        val out = ByteArray(length)
        var t = ByteArray(0)
        var pos = 0
        var counter = 1
        while (pos < length) {
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val n = minOf(t.size, length - pos)
            System.arraycopy(t, 0, out, pos, n)
            pos += n
            counter++
        }
        return out
    }

    fun sha512(ikm: ByteArray, salt: String, info: String, length: Int = 32): ByteArray =
        sha512(ikm, salt.toByteArray(), info.toByteArray(), length)
}

/** ChaCha20-Poly1305 AEAD (RFC 8439) with a 12-byte nonce. Ciphertext carries the 16-byte tag. */
object ChaChaPoly {
    const val TAG_LENGTH = 16

    fun seal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, aad: ByteArray? = null): ByteArray {
        val c = ChaCha20Poly1305()
        c.init(true, AEADParameters(KeyParameter(key), TAG_LENGTH * 8, pad12(nonce), aad))
        val out = ByteArray(c.getOutputSize(plaintext.size))
        val n = c.processBytes(plaintext, 0, plaintext.size, out, 0)
        c.doFinal(out, n)
        return out
    }

    fun open(key: ByteArray, nonce: ByteArray, ciphertext: ByteArray, aad: ByteArray? = null): ByteArray {
        val c = ChaCha20Poly1305()
        c.init(false, AEADParameters(KeyParameter(key), TAG_LENGTH * 8, pad12(nonce), aad))
        val out = ByteArray(c.getOutputSize(ciphertext.size))
        try {
            val n = c.processBytes(ciphertext, 0, ciphertext.size, out, 0)
            c.doFinal(out, n)
        } catch (e: Exception) {
            throw CryptoException("decryption failed: ${e.message}")
        }
        return out
    }

    /** Short nonces (e.g. "PS-Msg05") are left-padded with zeros to 12 bytes, as HAP does. */
    fun pad12(nonce: ByteArray): ByteArray =
        if (nonce.size >= 12) nonce else ByteArray(12 - nonce.size) + nonce
}

/**
 * Counter-based session cipher for encrypted channels after pair-verify.
 *
 * Nonce layouts differ per protocol:
 * - [NonceStyle.HAP8]: 4 zero bytes + 64-bit little-endian counter (AirPlay/HAP data channels).
 * - [NonceStyle.LE12]: 96-bit little-endian counter (Companion link).
 */
class SessionCipher(
    private val outKey: ByteArray,
    private val inKey: ByteArray,
    private val style: NonceStyle,
) {
    enum class NonceStyle { HAP8, LE12 }

    private var outCounter = 0L
    private var inCounter = 0L

    @Synchronized
    fun encrypt(plaintext: ByteArray, aad: ByteArray? = null): ByteArray =
        ChaChaPoly.seal(outKey, nonce(outCounter++), plaintext, aad)

    @Synchronized
    fun decrypt(ciphertext: ByteArray, aad: ByteArray? = null): ByteArray =
        ChaChaPoly.open(inKey, nonce(inCounter++), ciphertext, aad)

    private fun nonce(counter: Long): ByteArray {
        val n = ByteArray(12)
        val offset = if (style == NonceStyle.HAP8) 4 else 0
        for (i in 0 until 8) n[offset + i] = (counter ushr (8 * i)).toByte()
        return n
    }
}

/** Ed25519 long-term identity keys (raw 32-byte encodings). */
class Ed25519KeyPair(val privateKey: ByteArray) {
    private val priv = Ed25519PrivateKeyParameters(privateKey, 0)
    val publicKey: ByteArray = priv.generatePublicKey().encoded

    fun sign(message: ByteArray): ByteArray {
        val s = Ed25519Signer()
        s.init(true, priv)
        s.update(message, 0, message.size)
        return s.generateSignature()
    }

    companion object {
        fun generate(): Ed25519KeyPair = Ed25519KeyPair(randomBytes(32))

        fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
            if (publicKey.size != 32 || signature.size != 64) return false
            val v = Ed25519Signer()
            v.init(false, Ed25519PublicKeyParameters(publicKey, 0))
            v.update(message, 0, message.size)
            return v.verifySignature(signature)
        }
    }
}

/** Ephemeral X25519 key agreement. */
class X25519KeyPair private constructor(private val priv: X25519PrivateKeyParameters) {
    val publicKey: ByteArray = priv.generatePublicKey().encoded

    fun agree(peerPublic: ByteArray): ByteArray {
        val a = X25519Agreement()
        a.init(priv)
        val out = ByteArray(a.agreementSize)
        a.calculateAgreement(X25519PublicKeyParameters(peerPublic, 0), out, 0)
        return out
    }

    companion object {
        fun generate(): X25519KeyPair = X25519KeyPair(X25519PrivateKeyParameters(secureRandom))
        fun fromPrivate(raw: ByteArray): X25519KeyPair = X25519KeyPair(X25519PrivateKeyParameters(raw, 0))
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0) { "odd hex length" }
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
