package com.fearmikey.hearthremote.core.hap

import com.fearmikey.hearthremote.core.crypto.ChaChaPoly
import com.fearmikey.hearthremote.core.crypto.CryptoException
import com.fearmikey.hearthremote.core.crypto.Ed25519KeyPair
import com.fearmikey.hearthremote.core.crypto.Hkdf
import com.fearmikey.hearthremote.core.crypto.SrpClient
import com.fearmikey.hearthremote.core.crypto.X25519KeyPair
import com.fearmikey.hearthremote.core.crypto.hexToBytes
import com.fearmikey.hearthremote.core.crypto.toHex
import java.util.UUID

/** Pairing failed: wrong PIN, device refused, back-off, malformed reply. */
class PairingException(message: String, val tlvError: Int? = null) : Exception(message)

/**
 * Long-term credentials from a successful pair-setup.
 * [ltpk] device's Ed25519 public key, [ltsk] our Ed25519 private key,
 * [deviceId] device pairing identifier, [clientId] our pairing identifier.
 * Serialized like pyatv ("ltpk:ltsk:atv_id:client_id" in hex) so credentials are interchangeable.
 */
data class HapCredentials(
    val ltpk: ByteArray,
    val ltsk: ByteArray,
    val deviceId: ByteArray,
    val clientId: ByteArray,
) {
    fun serialize(): String = listOf(ltpk, ltsk, deviceId, clientId).joinToString(":") { it.toHex() }

    override fun equals(other: Any?): Boolean =
        other is HapCredentials && serialize() == other.serialize()

    override fun hashCode(): Int = serialize().hashCode()

    override fun toString(): String = "HapCredentials(deviceId=${String(deviceId)}, clientId=${String(clientId)})"

    companion object {
        fun parse(s: String): HapCredentials {
            val p = s.trim().split(":")
            if (p.size != 4) throw IllegalArgumentException("credentials need 4 fields")
            return HapCredentials(p[0].hexToBytes(), p[1].hexToBytes(), p[2].hexToBytes(), p[3].hexToBytes())
        }
    }
}

private fun Map<Int, ByteArray>.checkError(step: String) {
    val err = this[TlvTag.ERROR] ?: return
    val code = err.firstOrNull()?.toInt()?.and(0xFF) ?: 1
    val msg = when (code) {
        2 -> if (step.startsWith("pair-setup")) "authentication failed (wrong PIN?)" else "authentication failed (pairing removed on the TV?)"
        3 -> "device asks to wait before retrying"
        4 -> "device has too many pairings"
        5 -> "too many failed attempts"
        6 -> "device unavailable for pairing"
        7 -> "device busy"
        else -> "error $code"
    }
    throw PairingException("$step: $msg", code)
}

private fun Map<Int, ByteArray>.req(tag: Int, step: String): ByteArray =
    this[tag] ?: throw PairingException("$step: missing TLV $tag")

/**
 * Transport-independent HAP pair-setup client (M1..M6). The caller moves TLV bytes over its
 * transport (Companion OPACK frames, AirPlay HTTP POST /pair-setup):
 * ```
 * send(m1()); val m3 = m3(recv(), pin); send(m3); val m5 = m5(recv()); send(m5); creds = finish(recv())
 * ```
 * [extraM5] lets a protocol add TLV entries to the encrypted M5 payload (Companion sends a Name).
 */
class PairSetupClient(
    private val identity: Ed25519KeyPair = Ed25519KeyPair.generate(),
    val pairingId: ByteArray = UUID.randomUUID().toString().uppercase().toByteArray(),
) {
    private var srp: SrpClient? = null
    private var encryptKey: ByteArray? = null

    fun m1(method: Int = 0, flags: Int? = null): ByteArray {
        val e = mutableListOf(TlvTag.METHOD to Tlv8.byte(method), TlvTag.STATE to Tlv8.byte(1))
        if (flags != null) e += TlvTag.FLAGS to Tlv8.byte(flags)
        return Tlv8.encode(e)
    }

    /** Consumes M2 (salt + B) and returns M3 (A + proof). */
    fun m3(m2: ByteArray, pin: String): ByteArray {
        val t = Tlv8.decode(m2)
        t.checkError("pair-setup M2")
        val salt = t.req(TlvTag.SALT, "M2")
        val b = t.req(TlvTag.PUBLIC_KEY, "M2")
        val client = SrpClient(password = pin)
        val proof = client.processChallenge(salt, b)
        srp = client
        return Tlv8.encode(
            TlvTag.STATE to Tlv8.byte(3),
            TlvTag.PUBLIC_KEY to client.publicABytes,
            TlvTag.PROOF to proof,
        )
    }

    /** Consumes M4 (server proof) and returns M5 (our encrypted identity). */
    fun m5(m4: ByteArray, extraM5: List<Pair<Int, ByteArray>> = emptyList()): ByteArray {
        val t = Tlv8.decode(m4)
        t.checkError("pair-setup M4")
        val client = srp ?: throw IllegalStateException("m3 first")
        if (!client.verifyServerProof(t.req(TlvTag.PROOF, "M4"))) {
            throw PairingException("pair-setup M4: device proof mismatch")
        }
        val k = client.sessionKey
        val x = Hkdf.sha512(k, "Pair-Setup-Controller-Sign-Salt", "Pair-Setup-Controller-Sign-Info")
        val key = Hkdf.sha512(k, "Pair-Setup-Encrypt-Salt", "Pair-Setup-Encrypt-Info")
        encryptKey = key
        val signature = identity.sign(x + pairingId + identity.publicKey)
        val inner = Tlv8.encode(
            listOf(
                TlvTag.IDENTIFIER to pairingId,
                TlvTag.PUBLIC_KEY to identity.publicKey,
                TlvTag.SIGNATURE to signature,
            ) + extraM5,
        )
        val enc = ChaChaPoly.seal(key, "PS-Msg05".toByteArray(), inner)
        return Tlv8.encode(TlvTag.STATE to Tlv8.byte(5), TlvTag.ENCRYPTED_DATA to enc)
    }

    /** Consumes M6, verifies the device's signature and returns the long-term credentials. */
    fun finish(m6: ByteArray): HapCredentials {
        val t = Tlv8.decode(m6)
        t.checkError("pair-setup M6")
        val key = encryptKey ?: throw IllegalStateException("m5 first")
        val inner = try {
            Tlv8.decode(ChaChaPoly.open(key, "PS-Msg06".toByteArray(), t.req(TlvTag.ENCRYPTED_DATA, "M6")))
        } catch (e: CryptoException) {
            throw PairingException("pair-setup M6: ${e.message}")
        }
        val deviceId = inner.req(TlvTag.IDENTIFIER, "M6")
        val ltpk = inner.req(TlvTag.PUBLIC_KEY, "M6")
        val sig = inner.req(TlvTag.SIGNATURE, "M6")
        val deviceX = Hkdf.sha512(srp!!.sessionKey, "Pair-Setup-Accessory-Sign-Salt", "Pair-Setup-Accessory-Sign-Info")
        if (!Ed25519KeyPair.verify(ltpk, deviceX + deviceId + ltpk, sig)) {
            throw PairingException("pair-setup M6: device signature invalid")
        }
        return HapCredentials(ltpk, identity.privateKey, deviceId, pairingId)
    }
}

/**
 * Transport-independent HAP pair-verify client (M1..M4). After [m3] succeeds and the device
 * acknowledges M4 without error, derive channel keys from [sharedSecret] with [deriveKey]
 * (salts/infos are protocol specific).
 */
class PairVerifyClient(private val credentials: HapCredentials) {
    private val ephemeral = X25519KeyPair.generate()
    lateinit var sharedSecret: ByteArray
        private set

    fun m1(): ByteArray = Tlv8.encode(TlvTag.STATE to Tlv8.byte(1), TlvTag.PUBLIC_KEY to ephemeral.publicKey)

    /** Consumes M2 and returns M3. */
    fun m3(m2: ByteArray): ByteArray {
        val t = Tlv8.decode(m2)
        t.checkError("pair-verify M2")
        val devicePub = t.req(TlvTag.PUBLIC_KEY, "M2")
        val shared = ephemeral.agree(devicePub)
        sharedSecret = shared
        val key = Hkdf.sha512(shared, "Pair-Verify-Encrypt-Salt", "Pair-Verify-Encrypt-Info")
        val inner = try {
            Tlv8.decode(ChaChaPoly.open(key, "PV-Msg02".toByteArray(), t.req(TlvTag.ENCRYPTED_DATA, "M2")))
        } catch (e: CryptoException) {
            throw PairingException("pair-verify M2: ${e.message}")
        }
        val id = inner.req(TlvTag.IDENTIFIER, "M2")
        val sig = inner.req(TlvTag.SIGNATURE, "M2")
        if (!id.contentEquals(credentials.deviceId)) throw PairingException("pair-verify: unexpected device identity")
        if (!Ed25519KeyPair.verify(credentials.ltpk, devicePub + id + ephemeral.publicKey, sig)) {
            throw PairingException("pair-verify: device signature invalid")
        }
        val ourSig = Ed25519KeyPair(credentials.ltsk).sign(ephemeral.publicKey + credentials.clientId + devicePub)
        val enc = ChaChaPoly.seal(
            key,
            "PV-Msg03".toByteArray(),
            Tlv8.encode(TlvTag.IDENTIFIER to credentials.clientId, TlvTag.SIGNATURE to ourSig),
        )
        return Tlv8.encode(TlvTag.STATE to Tlv8.byte(3), TlvTag.ENCRYPTED_DATA to enc)
    }

    /** Checks M4 for an error. */
    fun finish(m4: ByteArray) {
        Tlv8.decode(m4).checkError("pair-verify M4")
    }

    fun deriveKey(salt: String, info: String): ByteArray = Hkdf.sha512(sharedSecret, salt, info)
}
