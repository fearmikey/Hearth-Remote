package com.fearmikey.hearthremote.core.crypto

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Client side of SRP-6a as Apple uses it for HAP pair-setup: RFC 5054 3072-bit group, SHA-512,
 * username "Pair-Setup", password = the PIN shown on the TV.
 *
 * Byte conventions follow what Apple TVs accept (and what pyatv/srptools send):
 * k = H(N | PAD(g)), u = H(PAD(A) | PAD(B)), x = H(salt | H("Pair-Setup:" | pin)),
 * K = H(S), M1 = H(H(N) xor H(g) | H(I) | salt | A | B | K), M2 = H(A | M1 | K),
 * where A, B, S are minimal big-endian encodings.
 */
class SrpClient(
    private val username: String = "Pair-Setup",
    private val password: String,
    private val privateA: BigInteger = BigInteger(1, randomBytes(32)),
) {
    val publicA: BigInteger = G.modPow(privateA, N)

    /** Minimal big-endian A, as sent in TLV PublicKey of M3. */
    val publicABytes: ByteArray get() = publicA.toUnsigned()

    lateinit var sessionKey: ByteArray
        private set
    private lateinit var m1: ByteArray

    /** Processes the device's salt and B; returns the client proof M1. */
    fun processChallenge(salt: ByteArray, serverPublicB: ByteArray): ByteArray {
        val b = BigInteger(1, serverPublicB)
        if (b.mod(N) == BigInteger.ZERO) throw CryptoException("invalid server public key")
        val u = BigInteger(1, sha512(pad(publicA), pad(b)))
        if (u == BigInteger.ZERO) throw CryptoException("invalid u")
        val x = BigInteger(1, sha512(salt, sha512("$username:$password".toByteArray())))
        val v = G.modPow(x, N)
        val base = b.subtract(K.multiply(v)).mod(N)
        val s = base.modPow(privateA.add(u.multiply(x)), N)
        sessionKey = sha512(s.toUnsigned())
        val hN = sha512(N.toUnsigned())
        val hG = sha512(G.toUnsigned())
        val xor = ByteArray(hN.size) { (hN[it].toInt() xor hG[it].toInt()).toByte() }
        m1 = sha512(xor, sha512(username.toByteArray()), salt, publicA.toUnsigned(), b.toUnsigned(), sessionKey)
        return m1
    }

    /** Checks the device's proof M2 from pair-setup M4. */
    fun verifyServerProof(m2: ByteArray): Boolean =
        MessageDigest.isEqual(m2, sha512(publicA.toUnsigned(), m1, sessionKey))

    companion object {
        val N: BigInteger = BigInteger(
            ("FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DD" +
                "EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED" +
                "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F" +
                "83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B" +
                "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA0510" +
                "15728E5A8AAAC42DAD33170D04507A33A85521ABDF1CBA64ECFB850458DBEF0A8AEA71575D060C7DB3970F85A6E1E4C7" +
                "ABF5AE8CDB0933D71E8C94E04A25619DCEE3D2261AD2EE6BF12FFA06D98A0864D87602733EC86A64521F2B18177B200C" +
                "BBE117577A615D6C770988C0BAD946E208E24FA074E5AB3143DB5BFCE0FD108E4B82D120A93AD2CAFFFFFFFFFFFFFFFF"),
            16,
        )
        val G: BigInteger = BigInteger.valueOf(5)
        private val K: BigInteger = BigInteger(1, sha512(N.toUnsigned(), pad(G)))

        private fun pad(v: BigInteger): ByteArray {
            val raw = v.toUnsigned()
            val len = (N.bitLength() + 7) / 8
            return if (raw.size >= len) raw else ByteArray(len - raw.size) + raw
        }

        internal fun sha512(vararg parts: ByteArray): ByteArray {
            val md = MessageDigest.getInstance("SHA-512")
            parts.forEach { md.update(it) }
            return md.digest()
        }
    }
}

/** Minimal unsigned big-endian encoding (no sign byte). */
internal fun BigInteger.toUnsigned(): ByteArray {
    val raw = toByteArray()
    return if (raw.size > 1 && raw[0] == 0.toByte()) raw.copyOfRange(1, raw.size) else raw
}
