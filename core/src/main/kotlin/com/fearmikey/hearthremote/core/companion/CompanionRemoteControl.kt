package com.fearmikey.hearthremote.core.companion

import com.fearmikey.hearthremote.core.api.ConnectionState
import com.fearmikey.hearthremote.core.api.KeyboardState
import com.fearmikey.hearthremote.core.api.LaunchableApp
import com.fearmikey.hearthremote.core.api.MediaCommand
import com.fearmikey.hearthremote.core.api.PowerState
import com.fearmikey.hearthremote.core.api.PressType
import com.fearmikey.hearthremote.core.api.RemoteControl
import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.core.api.TouchPhase
import com.fearmikey.hearthremote.core.hap.HapCredentials
import com.fearmikey.hearthremote.core.hap.PairVerifyClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * [RemoteControl] over an encrypted Companion link. Create with [connect], which pair-verifies,
 * starts the session (_systemInfo, _touchStart, _sessionStart, TVRCSessionStart, _tiStart,
 * event interests) and returns once the TV accepted it.
 *
 * Threading: blocking socket I/O runs on Dispatchers.IO; one reader coroutine dispatches responses
 * (matched by `_x`) and events (`_t` = 1). Losing the socket moves [connectionState] to
 * Disconnected(error); [close] is idempotent and moves it to Disconnected(null).
 */
class CompanionRemoteControl private constructor(
    private val conn: CompanionConnection,
    private val credentials: HapCredentials,
    private val clientName: String,
) : RemoteControl {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val state = MutableStateFlow<ConnectionState>(ConnectionState.Connecting)
    private val powerState = MutableStateFlow(PowerState.UNKNOWN)
    private val keyboardState = MutableStateFlow(KeyboardState())
    private val volumeState = MutableStateFlow<Boolean?>(null)
    private val volumeLevelState = MutableStateFlow<Float?>(null)
    /** Counts `_iMC` events with the volume bit; [setVolume] treats the next one as its confirmation. */
    private val volumeEvents = MutableStateFlow(0L)
    /** GetVolume triggers, conflated: a burst of `_iMC` events costs one request. */
    private val volumeRefresh = Channel<Unit>(Channel.CONFLATED)
    private val xid = AtomicLong(Random.nextLong(0, 0x10000))
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<Map<*, *>>>()
    private val subscribed = mutableListOf<String>()
    private val closed = AtomicBoolean(false)
    private val hidLock = Mutex()
    private val textLock = Mutex()
    private val readerDone = CountDownLatch(1)

    @Volatile private var sid = 0L
    @Volatile private var touchBaseNs = System.nanoTime()
    @Volatile private var textSessionActive = false

    override val connectionState: StateFlow<ConnectionState> = state.asStateFlow()
    override val power: StateFlow<PowerState> = powerState.asStateFlow()
    override val keyboard: StateFlow<KeyboardState> = keyboardState.asStateFlow()
    override val volumeControl: StateFlow<Boolean?> = volumeState.asStateFlow()
    override val volumeLevel: StateFlow<Float?> = volumeLevelState.asStateFlow()

    companion object {
        const val REQUEST_TIMEOUT_MS = 5000L
        const val CLOSE_LINGER_MS = 1000L
        /** Coalesces `_iMC` bursts (volume key repeat, slider drag) into one GetVolume. */
        const val VOLUME_REFRESH_DEBOUNCE_MS = 100L

        /** Connects, pair-verifies with [credentials] and starts the remote session. */
        suspend fun connect(host: String, port: Int, credentials: HapCredentials, clientName: String): CompanionRemoteControl {
            val conn = CompanionConnection.open(host, port)
            try {
                withContext(Dispatchers.IO) { pairVerify(conn, credentials) }
            } catch (e: Throwable) {
                conn.close()
                throw e
            }
            return startSession(conn, credentials, clientName)
        }

        /** Starts the remote session on an already verified (or, in tests, plain) connection. */
        internal suspend fun startSession(conn: CompanionConnection, credentials: HapCredentials, clientName: String): CompanionRemoteControl {
            val remote = CompanionRemoteControl(conn, credentials, clientName)
            remote.start()
            return remote
        }

        /** PV_Start {_pd: M1, _auTy: 4} / PV_Next {_pd: M3}, then ChaCha20 with HKDF keys (salt ""). */
        internal fun pairVerify(conn: CompanionConnection, credentials: HapCredentials) {
            val pv = PairVerifyClient(credentials)
            val m2 = conn.exchangeAuth(FrameType.PV_START, CompanionMessages.pairVerify(pv.m1(), first = true), "pair-verify M1")
            val m3 = pv.m3(m2)
            val m4 = conn.exchangeAuth(FrameType.PV_NEXT, CompanionMessages.pairVerify(m3, first = false), "pair-verify M3")
            pv.finish(m4)
            conn.enableEncryption(
                pv.deriveKey(CompanionFrames.ENCRYPTION_SALT, CompanionFrames.OUTPUT_INFO),
                pv.deriveKey(CompanionFrames.ENCRYPTION_SALT, CompanionFrames.INPUT_INFO),
            )
        }
    }

    private suspend fun start() {
        try {
            conn.setReadTimeout(0)
            scope.launch { readLoop() }
            scope.launch { volumeRefreshLoop() }
            request(
                "_systemInfo",
                CompanionMessages.systemInfo(
                    clientName,
                    credentials.clientId,
                    CompanionMessages.stableRpId(credentials.clientId),
                    CompanionMessages.stablePubId(credentials.clientId),
                ),
            )
            touchBaseNs = System.nanoTime()
            lastTouchNs = 0L
            request("_touchStart", CompanionMessages.touchStart())
            val localSid = Random.nextLong(0, 1L shl 32)
            val resp = request("_sessionStart", CompanionMessages.sessionStart(localSid))
            val remoteSid = (resp["_c"] as? Map<*, *>)?.get("_sid") as? Long
                ?: throw CompanionException("_sessionStart: missing _sid")
            sid = CompanionMessages.combinedSid(remoteSid, localSid)
            ignoreErrors { request("TVRCSessionStart", CompanionMessages.tvRcSessionStart()) }
            ignoreErrors {
                val ti = request("_tiStart", emptyMap())
                textSessionActive = true
                applyTextInput(ti["_c"] as? Map<*, *>)
            }
            subscribe("_iMC")
            ignoreErrors {
                val att = request("FetchAttentionState", emptyMap())
                powerState.value = CompanionMessages.powerFromSystemStatus((att["_c"] as? Map<*, *>)?.get("state") as? Long)
            }
            subscribe("SystemStatus")
            subscribe("TVSystemStatus")
            if (!closed.get()) state.value = ConnectionState.Connected
        } catch (e: Throwable) {
            connectionLost(e.message ?: e.javaClass.simpleName)
            throw e
        }
        if (closed.get()) throw CompanionException("connection lost during session start")
    }

    // ---- RemoteControl ----

    override suspend fun press(key: RemoteKey, type: PressType) {
        val plan = CompanionMessages.pressPlanFor(key, type)
            ?: throw UnsupportedOperationException("$key needs an audio stream and isn't supported over the Companion link")
        val t0 = System.nanoTime()
        fun ms() = (System.nanoTime() - t0) / 1_000_000
        hidLock.withLock {
            CompanionLog.d("press $key/$type: lock after ${ms()} ms")
            for (step in plan) {
                request("_hidC", CompanionMessages.hid(step.command, step.down))
                CompanionLog.d("press $key: ${step.command} ${if (step.down) "down" else "up"} acked at ${ms()} ms")
                if (step.delayAfterMs > 0) delay(step.delayAfterMs)
            }
        }
        // The TV also sends _iMC after a volume change; refreshing here covers TVs that don't.
        if (key == RemoteKey.VOLUME_UP || key == RemoteKey.VOLUME_DOWN) volumeRefresh.trySend(Unit)
    }

    /**
     * SetVolume, done when the TV answers or when its next volume `_iMC` arrives, whichever is first
     * (pyatv waits for the event, and a TV that applies the change may report it before replying).
     * The new level then comes in through GetVolume.
     */
    override suspend fun setVolume(level: Float) {
        val seen = volumeEvents.value
        coroutineScope {
            val reply = async { request("_mcc", CompanionMessages.setVolume(level)) }
            val event = async { volumeEvents.first { it > seen } }
            select<Unit> {
                reply.onAwait { }
                event.onAwait { }
            }
            coroutineContext.cancelChildren()
        }
        volumeRefresh.trySend(Unit)
    }

    /** One GetVolume per trigger; failures, garbage and missing `_vol` all mean "unknown" (null). */
    private suspend fun volumeRefreshLoop() {
        for (trigger in volumeRefresh) {
            delay(VOLUME_REFRESH_DEBOUNCE_MS)
            if (volumeState.value != true) continue
            val level = try {
                CompanionMessages.volumeLevel(request("_mcc", CompanionMessages.getVolume())["_c"] as? Map<*, *>)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CompanionLog.d("GetVolume failed: ${e.message}")
                null
            }
            volumeLevelState.value = if (volumeState.value == true) level else null
        }
    }

    override suspend fun media(command: MediaCommand) {
        request("_mcc", CompanionMessages.mediaControl(CompanionMessages.mediaFor(command)))
    }

    @Volatile private var lastTouchNs = 0L

    override suspend fun touch(phase: TouchPhase, x: Int, y: Int, eventTimeNanos: Long?) {
        // Timestamps relative to _touchStart, never going backwards (the TV computes velocity from them).
        val ns = synchronized(this) {
            val raw = ((eventTimeNanos ?: System.nanoTime()) - touchBaseNs).coerceAtLeast(0)
            maxOf(raw, lastTouchNs).also { lastTouchNs = it }
        }
        sendEvent("_hidT", CompanionMessages.touchEvent(ns, x, y, phase))
    }

    /** Wake is sent as a button release only, like the iOS remote; the TV confirms via SystemStatus. */
    override suspend fun turnOn() {
        hidLock.withLock { request("_hidC", CompanionMessages.hid(HidCommand.WAKE, down = false)) }
        powerState.value = PowerState.ON
    }

    override suspend fun turnOff() {
        hidLock.withLock { request("_hidC", CompanionMessages.hid(HidCommand.SLEEP, down = false)) }
        powerState.value = PowerState.OFF
    }

    override suspend fun apps(): List<LaunchableApp> {
        val resp = request("FetchLaunchableApplicationsEvent", emptyMap())
        return CompanionMessages.parseApps(resp["_c"] as? Map<*, *>)
    }

    override suspend fun launch(bundleId: String) {
        request("_launchApp", CompanionMessages.launchApp(bundleId))
    }

    override suspend fun setText(text: String) = textOperation(text, clear = true)

    override suspend fun appendText(text: String) = textOperation(text, clear = false)

    override suspend fun clearText() = textOperation("", clear = true)

    /**
     * Restarts the RTI session to get the current session UUID and text (as the iOS remote does),
     * then sends _tiC events. No-op when no text field is focused.
     */
    private suspend fun textOperation(text: String, clear: Boolean) = textLock.withLock {
        if (textSessionActive) {
            textSessionActive = false
            ignoreErrors { request("_tiStop", emptyMap()) }
        }
        val resp = request("_tiStart", emptyMap())
        textSessionActive = true
        val content = resp["_c"] as? Map<*, *>
        applyTextInput(content)
        val tiD = content?.get("_tiD") as? ByteArray ?: return@withLock
        val (uuid, currentText) = KeyedArchive.textInputSession(tiD)
        if (uuid == null) return@withLock
        var current = currentText ?: ""
        if (clear) {
            sendEvent("_tiC", CompanionMessages.textInput(KeyedArchive.clearTextPayload(uuid)))
            current = ""
        }
        if (text.isNotEmpty()) {
            sendEvent("_tiC", CompanionMessages.textInput(KeyedArchive.inputTextPayload(uuid, text)))
            current += text
        }
        keyboardState.value = KeyboardState(focused = true, text = current)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        state.value = ConnectionState.Disconnected(null)
        failPending("connection closed")
        val events = synchronized(subscribed) { subscribed.toList().also { subscribed.clear() } }
        val currentSid = sid
        val hadText = textSessionActive
        // Say goodbye without waiting for answers, off the caller's thread (close() may run on main).
        Thread {
            try {
                if (events.isNotEmpty()) sendRaw(CompanionMessages.event("_interest", CompanionMessages.deregisterEvents(events), xid.getAndIncrement()))
                sendRaw(CompanionMessages.request("_sessionStop", CompanionMessages.sessionStop(currentSid), xid.getAndIncrement()))
                sendRaw(CompanionMessages.request("_touchStop", CompanionMessages.touchStop(), xid.getAndIncrement()))
                if (hadText) sendRaw(CompanionMessages.request("_tiStop", emptyMap(), xid.getAndIncrement()))
                // Closing with unread replies in the receive buffer would reset the connection and
                // could drop these frames on the TV's side: half-close and let the TV hang up first.
                conn.shutdownOutput()
                readerDone.await(CLOSE_LINGER_MS, TimeUnit.MILLISECONDS)
            } catch (_: Exception) {
            } finally {
                conn.close()
                scope.cancel()
            }
        }.apply { isDaemon = true; name = "companion-close" }.start()
    }

    // ---- plumbing ----

    private fun sendRaw(message: Map<String, Any?>) = conn.sendOpack(FrameType.E_OPACK, message)

    private suspend fun request(identifier: String, content: Map<String, Any?>, timeoutMs: Long = REQUEST_TIMEOUT_MS): Map<*, *> {
        if (closed.get()) throw CompanionException("not connected")
        val x = xid.getAndIncrement()
        val deferred = CompletableDeferred<Map<*, *>>()
        pending[x] = deferred
        try {
            send(CompanionMessages.request(identifier, content, x))
            if (closed.get()) throw CompanionException("not connected")
            val resp = withTimeoutOrNull(timeoutMs) { deferred.await() }
                ?: throw CompanionException("$identifier: no response from the Apple TV")
            resp["_em"]?.let { throw CompanionException("$identifier failed: $it") }
            return resp
        } finally {
            pending.remove(x)
        }
    }

    private suspend fun sendEvent(identifier: String, content: Map<String, Any?>) {
        if (closed.get()) throw CompanionException("not connected")
        send(CompanionMessages.event(identifier, content, xid.getAndIncrement()))
    }

    private suspend fun send(message: Map<String, Any?>) = withContext(Dispatchers.IO) {
        try {
            sendRaw(message)
        } catch (e: IOException) {
            connectionLost(e.message ?: "write failed")
            throw e
        }
    }

    private suspend fun subscribe(event: String) {
        synchronized(subscribed) { if (event in subscribed) return else subscribed.add(event) }
        sendEvent("_interest", CompanionMessages.registerEvents(listOf(event)))
    }

    private suspend inline fun ignoreErrors(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (closed.get()) throw e
        }
    }

    private fun readLoop() {
        val error = try {
            while (true) {
                val frame = conn.read() ?: break
                if (frame.type !in FrameType.OPACK) continue
                val message = try {
                    Opack.decode(frame.payload) as? Map<*, *>
                } catch (e: Opack.OpackException) {
                    null
                } ?: continue
                handleMessage(message)
            }
            "connection closed by the Apple TV"
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
        readerDone.countDown()
        connectionLost(error)
    }

    private fun handleMessage(message: Map<*, *>) {
        when (message["_t"] as? Long) {
            MessageType.EVENT.toLong() -> handleEvent(message["_i"] as? String, message["_c"] as? Map<*, *>)
            MessageType.RESPONSE.toLong() -> (message["_x"] as? Long)?.let { pending.remove(it)?.complete(message) }
        }
    }

    private fun handleEvent(name: String?, content: Map<*, *>?) {
        when (name) {
            "SystemStatus", "TVSystemStatus" -> {
                val p = CompanionMessages.powerFromSystemStatus(content?.get("state") as? Long)
                if (p != PowerState.UNKNOWN) powerState.value = p
            }
            "_iMC" -> CompanionMessages.volumeFromMediaControlFlags(content)?.let {
                if (volumeState.value != it) CompanionLog.d("volume control ${if (it) "available" else "not available"} (_mcF=${content?.get("_mcF")})")
                volumeState.value = it
                if (it) {
                    volumeEvents.value++
                    volumeRefresh.trySend(Unit)
                } else {
                    volumeLevelState.value = null
                }
            }
            "_tiStarted" -> applyTextInput(content)
            "_tiStopped" -> keyboardState.value = KeyboardState(focused = false)
        }
    }

    /** Focus state from a _tiStart response or _tiStarted event: focused when `_tiD` is present. */
    private fun applyTextInput(content: Map<*, *>?) {
        keyboardState.value = textInputState(content)
    }

    private fun connectionLost(error: String) {
        if (!closed.compareAndSet(false, true)) return
        state.value = ConnectionState.Disconnected(error)
        failPending(error)
        conn.close()
        scope.cancel()
    }

    private fun failPending(reason: String) {
        val all = pending.values.toList()
        pending.clear()
        all.forEach { it.completeExceptionally(CompanionException(reason)) }
    }
}
