package com.fearmikey.hearthremote.core.companion

import com.fearmikey.hearthremote.core.api.PairingSession
import com.fearmikey.hearthremote.core.hap.HapCredentials
import com.fearmikey.hearthremote.core.hap.PairSetupClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * HAP pair-setup over the Companion link: PS_Start carries M1, PS_Next carries M3/M5, every
 * answer comes back in PS_Next, all as OPACK {_pd: TLV8, _pwTy: 1}. [begin] makes the TV show a
 * PIN; [finish] runs M3..M6. After a failed [finish] start over with a new session.
 */
class CompanionPairingSession(
    private val host: String,
    private val port: Int,
    private val clientName: String,
) : PairingSession {
    private val lock = Mutex()
    private val client = PairSetupClient()
    private var connection: CompanionConnection? = null
    private var m2: ByteArray? = null

    @Volatile private var closed = false

    override suspend fun begin() = lock.withLock {
        check(!closed) { "pairing session closed" }
        check(m2 == null) { "begin() already called" }
        val conn = CompanionConnection.open(host, port)
        connection = conn
        if (closed) conn.close()
        try {
            m2 = withContext(Dispatchers.IO) {
                conn.exchangeAuth(FrameType.PS_START, CompanionMessages.pairSetup(client.m1(method = 0)), "pair-setup M1")
            }
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    override suspend fun finish(pin: String): HapCredentials = lock.withLock {
        check(!closed) { "pairing session closed" }
        val conn = connection
        val challenge = m2
        if (conn == null || challenge == null) throw IllegalStateException("call begin() first")
        try {
            withContext(Dispatchers.IO) {
                val m3 = client.m3(challenge, pin.trim())
                val m4 = conn.exchangeAuth(FrameType.PS_NEXT, CompanionMessages.pairSetup(m3), "pair-setup M3")
                val m5 = client.m5(m4, extraM5 = listOf(companionNameTlv(clientName)))
                val m6 = conn.exchangeAuth(FrameType.PS_NEXT, CompanionMessages.pairSetup(m5), "pair-setup M5")
                client.finish(m6)
            }
        } finally {
            close()
        }
    }

    override fun close() {
        closed = true
        connection?.close()
    }
}
