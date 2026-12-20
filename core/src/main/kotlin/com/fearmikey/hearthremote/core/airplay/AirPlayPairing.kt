package com.fearmikey.hearthremote.core.airplay

import com.fearmikey.hearthremote.core.api.PairingSession
import com.fearmikey.hearthremote.core.hap.HapCredentials
import com.fearmikey.hearthremote.core.hap.PairSetupClient
import com.fearmikey.hearthremote.core.hap.PairingException
import com.fearmikey.hearthremote.core.hap.TlvTag
import java.io.ByteArrayOutputStream

/**
 * AirPlay 2 HAP PIN pairing over HTTP on the AirPlay port, following
 * pyatv/protocols/airplay/auth/hap.py (AirPlayHapPairSetupProcedure) and pairing.py:
 * begin(): POST /pair-pin-start (TV shows the PIN), POST /pair-setup M1 -> M2 (salt, B).
 * finish(pin): POST M3 (A, proof) -> M4, POST M5 (encrypted identity + OPACK {"name"}) -> M6.
 * All POSTs carry X-Apple-HKP: 3 and Content-Type application/octet-stream.
 */
class AirPlayPairing(
    private val host: String,
    private val port: Int,
    private val clientName: String,
) : PairingSession {
    private var connection: AirPlayHttpConnection? = null
    private var setup: PairSetupClient? = null
    private var m2: ByteArray? = null

    override suspend fun begin() {
        close()
        val conn = AirPlayHttpConnection.open(host, port)
        connection = conn
        try {
            conn.postPairing("/pair-pin-start", null)
            val client = PairSetupClient()
            setup = client
            m2 = conn.postPairing("/pair-setup", client.m1(method = 0)).body
        } catch (e: AirPlayHttpException) {
            close()
            throw PairingException("AirPlay pairing start failed: ${e.message}")
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    override suspend fun finish(pin: String): HapCredentials {
        val conn = connection ?: throw PairingException("pairing was not started")
        val client = setup ?: throw PairingException("pairing was not started")
        val start = m2 ?: throw PairingException("pairing was not started")
        try {
            val m4 = conn.postPairing("/pair-setup", client.m3(start, pin.padStart(4, '0'))).body
            val m5 = client.m5(m4, extraM5 = listOf(TlvTag.NAME to opackName(clientName)))
            val m6 = conn.postPairing("/pair-setup", m5).body
            return client.finish(m6)
        } catch (e: AirPlayHttpException) {
            throw PairingException("AirPlay pairing failed: ${e.message}")
        } finally {
            close()
        }
    }

    override fun close() {
        connection?.close()
        connection = null
        setup = null
        m2 = null
    }

    companion object {
        /**
         * OPACK encoding of `{"name": name}` (pyatv auth/hap_srp.py step3 adds it as TLV Name in M5).
         * Only what this dict needs: dict with 1 entry (0xE1) and UTF-8 strings.
         */
        fun opackName(name: String): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(0xE1)
            opackString(out, "name")
            opackString(out, name)
            return out.toByteArray()
        }

        private fun opackString(out: ByteArrayOutputStream, s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            when {
                b.size <= 0x20 -> out.write(0x40 + b.size)
                b.size <= 0xFF -> { out.write(0x61); out.write(b.size) }
                b.size <= 0xFFFF -> { out.write(0x62); out.write(b.size and 0xFF); out.write(b.size ushr 8) }
                else -> throw IllegalArgumentException("name too long")
            }
            out.write(b)
        }
    }
}
