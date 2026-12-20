package com.fearmikey.hearthremote.core.airplay

import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger

/**
 * Small RTSP client over the (encrypted) AirPlay control connection, modeled on
 * pyatv/support/rtsp.py RtspSession: every request carries CSeq (from 0), DACP-ID, Active-Remote,
 * Client-Instance and User-Agent AirPlay/550.10; dict bodies are sent as binary plists.
 */
class RtspSession(private val connection: AirPlayHttpConnection) {
    private val random = SecureRandom()
    private val cseq = AtomicInteger(0)

    val sessionId: Long = random.nextInt().toLong() and 0xFFFFFFFFL
    val dacpId: String = java.lang.Long.toHexString(random.nextLong()).uppercase().trimStart('0').ifEmpty { "0" }
    val activeRemote: Long = random.nextInt().toLong() and 0xFFFFFFFFL

    val uri: String
        get() {
            val ip = connection.localAddress
            return "rtsp://${if (ip.contains(':')) "[$ip]" else ip}/$sessionId"
        }

    suspend fun exchange(
        method: String,
        uri: String = this.uri,
        body: Any? = null,
        extraHeaders: List<Pair<String, String>> = emptyList(),
        allowError: Boolean = false,
        protocol: String = "RTSP/1.0",
    ): HttpResponse {
        val headers = mutableListOf(
            "CSeq" to cseq.getAndIncrement().toString(),
            "DACP-ID" to dacpId,
            "Active-Remote" to activeRemote.toString(),
            "Client-Instance" to dacpId,
        )
        headers += extraHeaders
        val bytes: ByteArray? = when (body) {
            null -> null
            is ByteArray -> body
            is Map<*, *> -> {
                headers += "Content-Type" to BPLIST_CONTENT_TYPE
                Bplist.encode(body)
            }
            else -> throw IllegalArgumentException("unsupported body type")
        }
        val request = HttpCodec.formatRequest(method, uri, protocol, USER_AGENT, null, headers, bytes)
        return connection.exchange(request, "$method $uri", allowError)
    }

    /** SETUP with a plist body; returns the decoded plist reply. */
    suspend fun setup(body: Map<String, Any>): Map<String, Any?> {
        val resp = exchange("SETUP", body = body)
        return Bplist.decodeDict(resp.body)
    }

    suspend fun record(): HttpResponse = exchange("RECORD")

    suspend fun feedback(): HttpResponse = exchange("POST", uri = "/feedback")

    suspend fun teardown(): HttpResponse = exchange("TEARDOWN", allowError = true)

    companion object {
        const val USER_AGENT = "AirPlay/550.10"
        const val BPLIST_CONTENT_TYPE = "application/x-apple-binary-plist"
    }
}
