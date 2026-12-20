package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.core.hap.PairingException
import com.fearmikey.hearthremote.tv.CoreError
import com.fearmikey.hearthremote.tv.classifyAirPlayError
import com.fearmikey.hearthremote.tv.classifyError
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class CoreErrorsTest {
    @Test
    fun notImplementedIsFriendly() {
        assertEquals(CoreError.NOT_AVAILABLE, classifyError(NotImplementedError("companion pairing")))
    }

    @Test
    fun pairingErrorsByTlvCode() {
        assertEquals(CoreError.WRONG_PIN, classifyError(PairingException("authentication failed (wrong PIN?)", 2)))
        assertEquals(CoreError.NOT_PAIRED, classifyError(PairingException("authentication failed", 2), duringPairVerify = true))
        assertEquals(CoreError.BUSY, classifyError(PairingException("device asks to wait before retrying", 3)))
        assertEquals(CoreError.BUSY, classifyError(PairingException("busy", 7)))
        assertEquals(CoreError.TOO_MANY_PAIRINGS, classifyError(PairingException("device has too many pairings", 4)))
        assertEquals(CoreError.UNKNOWN, classifyError(PairingException("odd", 1)))
        assertEquals(CoreError.WRONG_PIN, classifyError(PairingException("bad PIN")))
    }

    @Test
    fun networkErrorsThroughCauseChain() {
        assertEquals(CoreError.UNREACHABLE, classifyError(RuntimeException("x", ConnectException("refused"))))
        assertEquals(CoreError.UNREACHABLE, classifyError(UnknownHostException("atv")))
        assertEquals(CoreError.TIMEOUT, classifyError(SocketTimeoutException()))
        assertEquals(CoreError.CONNECTION_LOST, classifyError(IOException("stream closed")))
        assertEquals(CoreError.UNKNOWN, classifyError(IllegalStateException("weird")))
        assertEquals(CoreError.BUSY, classifyError(IllegalStateException("device busy")))
    }

    @Test
    fun coroutineTimeoutIsTimeout() {
        val t = runCatching { runBlocking { withTimeout(10) { delay(1000) } } }.exceptionOrNull()!!
        assertEquals(CoreError.TIMEOUT, classifyError(t))
    }

    @Test
    fun airPlayRefusedMeansAirPlayOff() {
        assertEquals(CoreError.AIRPLAY_OFF, classifyAirPlayError(java.net.ConnectException("ECONNREFUSED")))
        assertEquals(CoreError.AIRPLAY_OFF, classifyError(com.fearmikey.hearthremote.tv.AirPlayNotAnnouncedException()))
        assertEquals(CoreError.UNREACHABLE, classifyError(java.net.ConnectException("ECONNREFUSED")))
        assertEquals(CoreError.TIMEOUT, classifyAirPlayError(java.net.SocketTimeoutException()))
    }
}
