package com.fearmikey.hearthremote.tv

import com.fearmikey.hearthremote.core.hap.PairingException
import kotlinx.coroutines.TimeoutCancellationException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** User-facing failure classes for anything the app asks of :core. Each maps to one message. */
enum class CoreError {
    /** This build has no implementation for the protocol yet (NotImplementedError). */
    NOT_AVAILABLE,
    WRONG_PIN,
    /** The TV is busy with another pairing or asks to wait. */
    BUSY,
    /** The TV refuses new pairings (too many paired devices). */
    TOO_MANY_PAIRINGS,
    UNREACHABLE,
    TIMEOUT,
    /** Saved credentials were rejected (the pairing was removed on the TV). */
    NOT_PAIRED,
    /** The connection dropped. */
    CONNECTION_LOST,
    UNKNOWN,
}

// HAP TLV8 error codes (kTLVError_*).
private const val TLV_AUTHENTICATION = 2
private const val TLV_BACKOFF = 3
private const val TLV_MAX_PEERS = 4
private const val TLV_MAX_TRIES = 5
private const val TLV_UNAVAILABLE = 6
private const val TLV_BUSY = 7

/**
 * Classifies [t] (walking its cause chain). Pure, so the mapping is unit tested.
 * [duringPairVerify] marks errors from connecting with saved credentials: an authentication
 * failure there means the TV no longer knows this phone, not a wrong PIN.
 */
fun classifyError(t: Throwable, duringPairVerify: Boolean = false): CoreError {
    var cur: Throwable? = t
    val seen = HashSet<Throwable>()
    while (cur != null && seen.add(cur)) {
        when (cur) {
            is NotImplementedError -> return CoreError.NOT_AVAILABLE
            is TimeoutCancellationException, is SocketTimeoutException -> return CoreError.TIMEOUT
            is ConnectException, is NoRouteToHostException, is UnknownHostException, is PortUnreachableException ->
                return CoreError.UNREACHABLE
            is PairingException -> return classifyPairing(cur, duringPairVerify)
        }
        cur = cur.cause
    }
    // No typed cause: fall back to message keywords (protocol code may throw plain exceptions).
    val msg = generateSequence(t) { it.cause }.mapNotNull { it.message?.lowercase() }.joinToString(" ")
    return when {
        "pin" in msg || "authentication" in msg -> if (duringPairVerify) CoreError.NOT_PAIRED else CoreError.WRONG_PIN
        "busy" in msg || "wait" in msg -> CoreError.BUSY
        "timed out" in msg || "timeout" in msg -> CoreError.TIMEOUT
        "refused" in msg || "unreachable" in msg -> CoreError.UNREACHABLE
        t is IOException -> CoreError.CONNECTION_LOST
        else -> CoreError.UNKNOWN
    }
}

private fun classifyPairing(e: PairingException, verify: Boolean): CoreError = when (e.tlvError) {
    TLV_AUTHENTICATION -> if (verify) CoreError.NOT_PAIRED else CoreError.WRONG_PIN
    TLV_BACKOFF, TLV_BUSY, TLV_UNAVAILABLE, TLV_MAX_TRIES -> CoreError.BUSY
    TLV_MAX_PEERS -> CoreError.TOO_MANY_PAIRINGS
    else -> {
        val m = e.message.orEmpty().lowercase()
        when {
            "pin" in m || "authentication" in m -> if (verify) CoreError.NOT_PAIRED else CoreError.WRONG_PIN
            else -> if (verify) CoreError.NOT_PAIRED else CoreError.UNKNOWN
        }
    }
}
