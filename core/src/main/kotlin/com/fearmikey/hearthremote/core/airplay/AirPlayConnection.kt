package com.fearmikey.hearthremote.core.airplay

import com.fearmikey.hearthremote.core.hap.HapCredentials
import com.fearmikey.hearthremote.core.hap.PairVerifyClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.IOException

/** Connection to the TV lost or closed while a request was in flight. */
class AirPlayConnectionException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Request/response connection to the AirPlay port (HTTP for pairing, RTSP after pair-verify), as
 * pyatv's HttpConnection. One request at a time; the response is read on the calling coroutine.
 */
class AirPlayHttpConnection private constructor(val socket: HapSocket) : Closeable {
    private val buffer = ByteBuf()
    private val mutex = Mutex()

    val localAddress: String get() = socket.localAddress
    val remoteAddress: String get() = socket.remoteAddress

    /** Sends [request] (already formatted) and returns the parsed response. Throws on non-2xx. */
    suspend fun exchange(request: ByteArray, describe: String, allowError: Boolean = false): HttpResponse =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    socket.write(request)
                    var resp: HttpResponse? = HttpCodec.parseResponse(buffer)
                    while (resp == null) {
                        val chunk = socket.read() ?: throw AirPlayConnectionException("connection closed by TV ($describe)")
                        buffer.append(chunk)
                        resp = HttpCodec.parseResponse(buffer)
                    }
                    if (!allowError && resp.code !in 200..299) {
                        throw AirPlayHttpException(resp.code, "$describe failed: ${resp.code} ${resp.message}")
                    }
                    resp
                } catch (e: AirPlayHttpException) {
                    throw e
                } catch (e: AirPlayConnectionException) {
                    throw e
                } catch (e: IOException) {
                    throw AirPlayConnectionException("$describe: ${e.message}", e)
                }
            }
        }

    /** POST with pyatv's AirPlay pairing headers (pyatv/protocols/airplay/auth/hap.py _AIRPLAY_HEADERS). */
    suspend fun postPairing(path: String, body: ByteArray?): HttpResponse =
        exchange(
            HttpCodec.formatRequest(
                "POST",
                path,
                "HTTP/1.1",
                headers = PAIRING_HEADERS,
                body = body,
            ),
            "POST $path",
        )

    /**
     * HAP pair-verify over POST /pair-verify, then switch the connection to HAP encryption with the
     * control keys (pyatv/protocols/airplay/auth/__init__.py verify_connection). Returns the
     * verifier so channel keys can be derived from the same shared secret.
     */
    suspend fun pairVerify(credentials: HapCredentials): PairVerifyClient {
        val verifier = PairVerifyClient(credentials)
        val m2 = postPairing("/pair-verify", verifier.m1()).body
        val m4 = postPairing("/pair-verify", verifier.m3(m2)).body
        verifier.finish(m4)
        socket.framing = HapFraming(
            verifier.deriveKey(CONTROL_SALT, CONTROL_OUTPUT_INFO),
            verifier.deriveKey(CONTROL_SALT, CONTROL_INPUT_INFO),
        )
        return verifier
    }

    override fun close() = socket.close()

    companion object {
        const val CONTROL_SALT = "Control-Salt"
        const val CONTROL_OUTPUT_INFO = "Control-Write-Encryption-Key"
        const val CONTROL_INPUT_INFO = "Control-Read-Encryption-Key"

        val PAIRING_HEADERS = listOf(
            "User-Agent" to "AirPlay/320.20",
            "Connection" to "keep-alive",
            "X-Apple-HKP" to "3",
            "Content-Type" to "application/octet-stream",
        )

        suspend fun open(host: String, port: Int): AirPlayHttpConnection = withContext(Dispatchers.IO) {
            try {
                AirPlayHttpConnection(HapSocket.connect(host, port))
            } catch (e: IOException) {
                throw AirPlayConnectionException("cannot connect to $host:$port: ${e.message}", e)
            }
        }
    }
}
