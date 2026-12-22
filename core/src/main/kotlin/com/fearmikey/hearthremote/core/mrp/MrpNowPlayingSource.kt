package com.fearmikey.hearthremote.core.mrp

import com.fearmikey.hearthremote.core.airplay.AirPlayClientInfo
import com.fearmikey.hearthremote.core.airplay.AirPlayHttpException
import com.fearmikey.hearthremote.core.airplay.Ap2Session
import com.fearmikey.hearthremote.core.airplay.NowPlayingLog
import com.fearmikey.hearthremote.core.api.ConnectionState
import com.fearmikey.hearthremote.core.api.NowPlaying
import com.fearmikey.hearthremote.core.api.NowPlayingSource
import com.fearmikey.hearthremote.core.api.VolumeCapabilities
import com.fearmikey.hearthremote.core.hap.HapCredentials
import com.fearmikey.hearthremote.core.hap.PairingException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Now-playing connection failed (credentials rejected, protocol error, timeout). */
class NowPlayingException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * NowPlayingSource over the AirPlay 2 MRP tunnel. MRP startup follows pyatv's MrpProtocol.start
 * (pyatv/protocols/mrp/protocol.py) for a tunnel without MRP-level credentials: DEVICE_INFO
 * (awaits the TV's DEVICE_INFO), SET_CONNECTION_STATE Connected, CLIENT_UPDATES_CONFIG. Replies are
 * matched by ProtocolMessage.identifier and not fed to the player state (like pyatv's outstanding
 * requests); everything else goes to [PlayerStateManager].
 */
class MrpNowPlayingSource private constructor(
    private val host: String,
    private val port: Int,
    private val credentials: HapCredentials,
    private val clientName: String,
) : NowPlayingSource {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val session = Ap2Session(host, port, credentials, AirPlayClientInfo.forCredentials(clientName, credentials), scope)
    private val outstanding = ConcurrentHashMap<String, CompletableDeferred<MrpMessage>>()
    private val psm = PlayerStateManager()
    private val closed = AtomicBoolean(false)
    private val artworkCache = LinkedHashMap<String, ByteArray>()

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Connecting)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    override val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()

    private val _volumeCapabilities = MutableStateFlow<VolumeCapabilities?>(null)
    override val volumeCapabilities: StateFlow<VolumeCapabilities?> = _volumeCapabilities.asStateFlow()

    /** The TV's output-device id (DEVICE_INFO reply), to pick its volume capabilities from others'. */
    @Volatile private var deviceUid: String? = null
    private val volumeCapabilitiesLogged = AtomicBoolean(false)

    private suspend fun start() {
        try {
            session.connect()
            session.setupRemoteControl(::onProtobuf, ::onLost)
        } catch (e: PairingException) {
            throw NowPlayingException("Apple TV rejected the AirPlay credentials (pair again): ${e.message}", e)
        } catch (e: AirPlayHttpException) {
            if (e.code == 470) throw NowPlayingException("Apple TV rejected the AirPlay credentials (pair again)", e)
            throw NowPlayingException("AirPlay setup failed: ${e.message}", e)
        }
        session.startKeepAlive(::onLost)
        val info = sendAndReceive { id ->
            Mrp.deviceInfo(clientName, String(credentials.clientId), "18G82", id)
        }
        NowPlayingLog.d("MRP: device info reply type ${info.type}")
        deviceUid = deviceUidFromDeviceInfo(info.inner(Mrp.EXT_DEVICE_INFO))
        // Socket writes must never run on the caller's thread (Android main thread throws NetworkOnMainThreadException).
        withContext(Dispatchers.IO) { send(Mrp.setConnectionState()) }
        sendAndReceive { id -> Mrp.clientUpdatesConfig(id) }
        if (!closed.get()) _connectionState.value = ConnectionState.Connected
    }

    private fun send(message: ByteArray) {
        if (closed.get()) throw IOException("closed")
        session.sendProtobuf(message)
    }

    private suspend fun sendAndReceive(timeoutMs: Long = 5_000, build: (String) -> ByteArray): MrpMessage {
        val id = Mrp.newId()
        val deferred = CompletableDeferred<MrpMessage>()
        outstanding[id] = deferred
        try {
            withContext(Dispatchers.IO) { send(build(id)) }
            return withTimeout(timeoutMs) { deferred.await() }
        } finally {
            outstanding.remove(id)
        }
    }

    private fun onProtobuf(raw: ByteArray) {
        val msg = MrpMessage(raw)
        val waiter = msg.identifier?.let { outstanding[it] }
        if (waiter != null) {
            waiter.complete(msg)
            return
        }
        if (msg.type == Mrp.VOLUME_CONTROL_AVAILABILITY || msg.type == Mrp.VOLUME_CONTROL_CAPABILITIES_DID_CHANGE) {
            onVolumeCapabilities(msg)
            return
        }
        synchronized(psm) {
            if (psm.handle(msg)) _nowPlaying.value = psm.snapshot()
        }
    }

    private fun onVolumeCapabilities(msg: MrpMessage) {
        val caps = volumeCapabilitiesFrom(msg, deviceUid)
        // Once per session, so a real TV's log shows what it announces (the slider depends on it).
        if (volumeCapabilitiesLogged.compareAndSet(false, true) || (caps != null && caps != _volumeCapabilities.value)) {
            NowPlayingLog.d("MRP: volume capabilities ${caps ?: "ignored"} (message type ${msg.type})")
        }
        if (caps != null) _volumeCapabilities.value = caps
    }

    private fun onLost(error: Throwable?) {
        if (!closed.compareAndSet(false, true)) return
        _connectionState.value = ConnectionState.Disconnected(error?.message ?: "connection lost")
        shutdown(IOException("connection lost", error))
    }

    private fun shutdown(cause: Throwable) {
        session.close()
        outstanding.values.forEach { it.completeExceptionally(cause) }
        outstanding.clear()
        scope.cancel()
    }

    override suspend fun artwork(widthPx: Int): ByteArray? {
        val (id, location) = synchronized(psm) { psm.artworkId() to psm.playing.location }
        if (id == null) return null
        val key = "$id@$widthPx"
        synchronized(artworkCache) { artworkCache[key]?.let { return it } }
        val resp = sendAndReceive { reqId ->
            Mrp.playbackQueueRequest(location, widthPx.toDouble(), -1.0, reqId)
        }
        val queue = resp.inner(Mrp.EXT_SET_STATE)?.message(3)?.let { PlaybackQueueInfo.from(it) } ?: return null
        // pyatv indexes contentItems[location]; fall back to the first item that has artwork.
        val item = queue.items.getOrNull(location)?.takeIf { it.artworkData != null }
            ?: queue.items.firstOrNull { it.artworkData != null }
        val data = item?.artworkData?.takeIf { it.isNotEmpty() } ?: return null
        synchronized(artworkCache) {
            artworkCache[key] = data
            while (artworkCache.size > 4) artworkCache.remove(artworkCache.keys.first())
        }
        return data
    }

    override suspend fun seek(positionSec: Double) {
        val resp = sendAndReceive { id -> Mrp.seekToPosition(positionSec, id) }
        val sendError = resp.inner(Mrp.EXT_SEND_COMMAND_RESULT)?.int(1) ?: 0
        if (sendError != 0) NowPlayingLog.d("MRP: seek returned sendError $sendError")
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        _connectionState.value = ConnectionState.Disconnected(null)
        shutdown(IOException("closed"))
    }

    companion object {
        /** Connects, sets up the tunnel and the MRP session; suspends until it is ready. */
        suspend fun connect(host: String, port: Int, credentials: HapCredentials, clientName: String): MrpNowPlayingSource {
            val source = MrpNowPlayingSource(host, port, credentials, clientName)
            try {
                source.start()
            } catch (e: Throwable) {
                source.close()
                throw e
            }
            if (source.closed.get()) {
                throw NowPlayingException((source.connectionState.value as? ConnectionState.Disconnected)?.error ?: "connection lost")
            }
            return source
        }
    }
}
