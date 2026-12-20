package com.fearmikey.hearthremote.core.airplay

import com.fearmikey.hearthremote.core.hap.HapCredentials
import com.fearmikey.hearthremote.core.hap.PairVerifyClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Optional debug log for the AirPlay/MRP stack (the app can route it to logcat). */
object NowPlayingLog {
    @Volatile
    var sink: ((String) -> Unit)? = null

    fun d(msg: String) {
        sink?.invoke(msg)
    }
}

/** Identity we present in the RTSP SETUP (pyatv InfoSettings). */
data class AirPlayClientInfo(
    val name: String,
    val deviceId: String,
    val macAddress: String,
    val model: String = "iPhone10,6",
    val osName: String = "iPhone OS",
    val osVersion: String = "14.7.1",
    val osBuild: String = "18G82",
) {
    companion object {
        /** Stable, locally administered MAC-style id derived from our pairing identifier. */
        fun forCredentials(name: String, credentials: HapCredentials): AirPlayClientInfo {
            val h = MessageDigest.getInstance("SHA-256").digest(credentials.clientId)
            h[0] = ((h[0].toInt() or 0x02) and 0xFE).toByte()
            val mac = (0 until 6).joinToString(":") { "%02X".format(h[it]) }
            return AirPlayClientInfo(name = name, deviceId = mac, macAddress = mac)
        }
    }
}

/**
 * AirPlay 2 session used only as a remote-control tunnel, following
 * pyatv/protocols/airplay/ap2_session.py (AP2Session) and channels.py:
 * 1. connect: TCP to the AirPlay port, HAP pair-verify over HTTP, enable control-channel encryption.
 * 2. SETUP (isRemoteControlOnly) -> eventPort; open the event channel (keys Events-Salt, read/write
 *    infos swapped because the channel is logically the receiver's) and answer its requests with 200.
 * 3. RECORD.
 * 4. SETUP streams [{type 130, controlType 2, seed, clientUUID, ...}] -> dataPort; open the data
 *    channel with keys "DataStream-Salt<seed>" / DataStream-Output/Input-Encryption-Key.
 * 5. POST /feedback every 2 s as keep-alive.
 */
class Ap2Session(
    private val host: String,
    private val port: Int,
    private val credentials: HapCredentials,
    private val info: AirPlayClientInfo,
    private val scope: CoroutineScope,
) {
    private var connection: AirPlayHttpConnection? = null
    private var verifier: PairVerifyClient? = null
    private var rtsp: RtspSession? = null
    private var eventSocket: HapSocket? = null
    private var dataSocket: HapSocket? = null
    private val jobs = mutableListOf<Job>()
    private val closed = AtomicBoolean(false)
    private val random = SecureRandom()

    /** pyatv DataStreamChannel.send_seqno: random, fixed for the session. */
    private val sendSeqno: Long = 0x100000000L + (random.nextLong() and 0x7FFFFFFFFFFFFFFFL) % 0xFFFFFFFFL

    suspend fun connect() {
        NowPlayingLog.d("AirPlay: connecting to $host:$port")
        val conn = AirPlayHttpConnection.open(host, port)
        connection = conn
        verifier = conn.pairVerify(credentials)
        rtsp = RtspSession(conn)
        NowPlayingLog.d("AirPlay: pair-verify done, control channel encrypted")
    }

    /**
     * Opens event + data channels. [onProtobuf] receives each MRP ProtocolMessage; [onLost] is
     * called once if the data channel closes or fails (not after [close]).
     */
    suspend fun setupRemoteControl(onProtobuf: (ByteArray) -> Unit, onLost: (Throwable?) -> Unit) {
        val r = rtsp ?: throw IllegalStateException("not connected")
        val remote = connection!!.remoteAddress
        setupEventChannel(r, remote)
        r.record()
        setupDataChannel(r, remote, onProtobuf, onLost)
    }

    private suspend fun setupEventChannel(r: RtspSession, remote: String) {
        val resp = r.setup(
            mapOf(
                "isRemoteControlOnly" to true,
                "osName" to info.osName,
                "sourceVersion" to "550.10",
                "timingProtocol" to "None",
                "model" to info.model,
                "deviceID" to info.deviceId,
                "osVersion" to info.osVersion,
                "osBuildVersion" to info.osBuild,
                "macAddress" to info.macAddress,
                "sessionUUID" to UUID.randomUUID().toString().uppercase(),
                "name" to info.name,
            ),
        )
        val eventPort = (resp["eventPort"] as? Number)?.toInt()
            ?: throw IOException("SETUP reply without eventPort: $resp")
        NowPlayingLog.d("AirPlay: event port $eventPort")
        val v = verifier!!
        val sock = openSocket(remote, eventPort)
        // Read/write infos reversed: the event channel belongs to the receiver (ap2_session.py).
        sock.framing = HapFraming(v.deriveKey(EVENTS_SALT, EVENTS_READ_INFO), v.deriveKey(EVENTS_SALT, EVENTS_WRITE_INFO))
        eventSocket = sock
        jobs += scope.launch(Dispatchers.IO) { eventLoop(sock) }
    }

    private suspend fun setupDataChannel(
        r: RtspSession,
        remote: String,
        onProtobuf: (ByteArray) -> Unit,
        onLost: (Throwable?) -> Unit,
    ) {
        // pyatv uses randint(0, 2**64); stay below 2**63 so the plist integer is the same signed or unsigned.
        val seed = random.nextLong() and 0x7FFFFFFFFFFFFFFFL
        val resp = r.setup(
            mapOf(
                "streams" to listOf(
                    mapOf(
                        "controlType" to 2,
                        "channelID" to UUID.randomUUID().toString().uppercase(),
                        "seed" to seed,
                        "clientUUID" to UUID.randomUUID().toString().uppercase(),
                        "type" to 130,
                        "wantsDedicatedSocket" to true,
                        "clientTypeUUID" to "1910A70F-DBC0-4242-AF95-115DB30604E1",
                    ),
                ),
            ),
        )
        val stream = (resp["streams"] as? List<*>)?.firstOrNull() as? Map<*, *>
        val dataPort = (stream?.get("dataPort") as? Number)?.toInt()
            ?: throw IOException("SETUP reply without dataPort: $resp")
        NowPlayingLog.d("AirPlay: data port $dataPort")
        val v = verifier!!
        val salt = DATASTREAM_SALT + seed.toString()
        val sock = openSocket(remote, dataPort)
        sock.framing = HapFraming(v.deriveKey(salt, DATASTREAM_OUTPUT_INFO), v.deriveKey(salt, DATASTREAM_INPUT_INFO))
        dataSocket = sock
        jobs += scope.launch(Dispatchers.IO) { dataLoop(sock, onProtobuf, onLost) }
    }

    private suspend fun openSocket(host: String, port: Int): HapSocket = withContext(Dispatchers.IO) {
        HapSocket.connect(host, port, readTimeoutMs = 0)
    }

    private fun eventLoop(sock: HapSocket) {
        val buf = ByteBuf()
        try {
            while (true) {
                val chunk = sock.read() ?: break
                buf.append(chunk)
                while (true) {
                    val req = HttpCodec.parseRequest(buf) ?: break
                    NowPlayingLog.d("AirPlay event: $req")
                    val headers = mutableListOf("Content-Length" to "0", "Audio-Latency" to "0")
                    req.headers["Server"]?.let { headers += "Server" to it }
                    req.headers["CSeq"]?.let { headers += "CSeq" to it }
                    sock.write(HttpCodec.formatResponse(req.protocol, req.version, 200, "OK", headers))
                }
            }
            NowPlayingLog.d("AirPlay: event channel closed")
        } catch (e: Exception) {
            if (!closed.get()) NowPlayingLog.d("AirPlay: event channel error: $e")
        }
    }

    private fun dataLoop(sock: HapSocket, onProtobuf: (ByteArray) -> Unit, onLost: (Throwable?) -> Unit) {
        val buf = ByteBuf()
        var error: Throwable? = null
        try {
            while (true) {
                val chunk = sock.read() ?: break
                buf.append(chunk)
                while (true) {
                    val msg = DataStream.decode(buf) ?: break
                    val data = DataStream.protobufData(msg.payload)
                    if (data != null) {
                        for (pb in DataStream.decodeProtobufs(data)) {
                            try {
                                onProtobuf(pb)
                            } catch (e: Exception) {
                                NowPlayingLog.d("MRP: failed to handle message: $e")
                            }
                        }
                    } else if (msg.payload.isNotEmpty()) {
                        NowPlayingLog.d("AirPlay data: unsupported payload $msg")
                    }
                    if (msg.isSync) sock.write(DataStream.reply(msg.seqno))
                }
            }
        } catch (e: Exception) {
            error = e
        }
        if (!closed.get()) {
            NowPlayingLog.d("AirPlay: data channel lost: ${error ?: "closed by TV"}")
            onLost(error ?: IOException("connection closed by Apple TV"))
        }
    }

    /** Sends one MRP ProtocolMessage over the data channel (pyatv DataStreamChannel.send_protobuf). */
    fun sendProtobuf(message: ByteArray) {
        val sock = dataSocket ?: throw IOException("data channel not open")
        sock.write(DataStream.syncWithProtobufs(sendSeqno, listOf(message)))
    }

    /** Starts the 2 s /feedback keep-alive; [onLost] after the first attempt plus one retry fail. */
    fun startKeepAlive(onLost: (Throwable) -> Unit) {
        val r = rtsp ?: return
        jobs += scope.launch {
            var attempts = 0
            while (isActive && !closed.get()) {
                if (attempts == 0) delay(FEEDBACK_INTERVAL_MS)
                try {
                    r.feedback()
                    attempts = 0
                } catch (e: Exception) {
                    if (closed.get()) break
                    attempts++
                    if (attempts > 1) {
                        NowPlayingLog.d("AirPlay: feedback failed: $e")
                        onLost(e)
                        break
                    }
                }
            }
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        jobs.forEach { it.cancel() }
        eventSocket?.close()
        dataSocket?.close()
        connection?.close()
    }

    companion object {
        const val FEEDBACK_INTERVAL_MS = 2_000L
        const val EVENTS_SALT = "Events-Salt"
        const val EVENTS_WRITE_INFO = "Events-Write-Encryption-Key"
        const val EVENTS_READ_INFO = "Events-Read-Encryption-Key"
        const val DATASTREAM_SALT = "DataStream-Salt"
        const val DATASTREAM_OUTPUT_INFO = "DataStream-Output-Encryption-Key"
        const val DATASTREAM_INPUT_INFO = "DataStream-Input-Encryption-Key"
    }
}
