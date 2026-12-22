package com.fearmikey.hearthremote.remote

import android.app.Application
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fearmikey.hearthremote.appContainer
import com.fearmikey.hearthremote.core.api.ConnectionState
import com.fearmikey.hearthremote.core.api.KeyboardState
import com.fearmikey.hearthremote.core.api.LaunchableApp
import com.fearmikey.hearthremote.core.api.MediaCommand
import com.fearmikey.hearthremote.core.api.NowPlaying
import com.fearmikey.hearthremote.core.api.NowPlayingSource
import com.fearmikey.hearthremote.core.api.PlaybackState
import com.fearmikey.hearthremote.core.api.PowerState
import com.fearmikey.hearthremote.core.api.PressType
import com.fearmikey.hearthremote.core.api.RemoteControl
import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.core.api.VolumeCapabilities
import com.fearmikey.hearthremote.core.hap.HapCredentials
import com.fearmikey.hearthremote.data.FavoriteApp
import com.fearmikey.hearthremote.data.Favorites
import com.fearmikey.hearthremote.data.PinResult
import com.fearmikey.hearthremote.tv.CoreError
import com.fearmikey.hearthremote.tv.DEFAULT_AIRPLAY_PORT
import com.fearmikey.hearthremote.tv.DEFAULT_COMPANION_PORT
import com.fearmikey.hearthremote.tv.backendFor
import com.fearmikey.hearthremote.tv.classifyAirPlayError
import com.fearmikey.hearthremote.tv.classifyError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

sealed interface RemoteStatus {
    data object Connecting : RemoteStatus
    data object Connected : RemoteStatus
    /** No Companion credentials stored: pair first. */
    data object NotPaired : RemoteStatus
    data class Failed(val error: CoreError) : RemoteStatus
}

sealed interface NowPlayingStatus {
    /** No AirPlay pairing (or the TV has no AirPlay port): show the hint instead. */
    data object Unpaired : NowPlayingStatus
    data object Connecting : NowPlayingStatus
    data object Connected : NowPlayingStatus
    data class Failed(val error: CoreError) : NowPlayingStatus
}

sealed interface AppsState {
    data object Idle : AppsState
    data object Loading : AppsState
    data class Loaded(val apps: List<LaunchableApp>) : AppsState
    data class Failed(val error: CoreError) : AppsState
}

/**
 * One remote session: the Companion [RemoteControl] plus, with AirPlay credentials, a
 * [NowPlayingSource]. Every core call is wrapped; failures become [RemoteStatus.Failed] or an
 * [errors] event (snackbar), never a crash. The screen calls [open] on entry and [close] when it
 * leaves (the ViewModel outlives the screen).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteViewModel(app: Application) : AndroidViewModel(app) {
    private val container = app.appContainer

    private val _status = MutableStateFlow<RemoteStatus>(RemoteStatus.Connecting)
    val status: StateFlow<RemoteStatus> = _status.asStateFlow()

    private val remote = MutableStateFlow<RemoteControl?>(null)
    private val source = MutableStateFlow<NowPlayingSource?>(null)

    val power: StateFlow<PowerState> = remote.flatMapLatest { it?.power ?: flowOf(PowerState.UNKNOWN) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PowerState.UNKNOWN)
    val keyboard: StateFlow<KeyboardState> = remote.flatMapLatest { it?.keyboard ?: flowOf(KeyboardState()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, KeyboardState())
    /** False when the connected TV can't change the volume (see RemoteControl.volumeControl). */
    val volumeControl: StateFlow<Boolean?> = remote.flatMapLatest { it?.volumeControl ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** The level the TV reports (RemoteControl.volumeLevel), null when it doesn't. */
    private val reportedVolume: StateFlow<Float?> = remote.flatMapLatest { it?.volumeLevel ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** Slider position while dragging and while the volume presses go out (optimistic UI). */
    private val volumeOptimistic = MutableStateFlow<Float?>(null)
    private val volumeDragging = MutableStateFlow(false)
    /**
     * What is known about this TV's reported level (moves / announced relative-only / seen not to
     * move), remembered per TV in DeviceStore; see volumeSliderAllowed and VolumeStaticDetector.
     */
    private val volumeMark = MutableStateFlow(VolumeMark.UNKNOWN)
    /** Volume capabilities the TV announced over the AirPlay now-playing link; null while unknown. */
    private val volumeCapabilities: StateFlow<VolumeCapabilities?> = source.flatMapLatest { it?.volumeCapabilities ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** The reported level the UI may show: none until the level is known to be real (see volumeSliderAllowed). */
    private val usableVolume: StateFlow<Float?> = combine(reportedVolume, volumeCapabilities, volumeMark) { level, caps, mark ->
        if (volumeSliderAllowed(caps, mark)) level else null
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /**
     * Volume slider level 0..1: the TV's reported level, or the optimistic one while dragging and
     * stepping. Null when the TV doesn't report a level, or one not known to be real (HDMI-CEC TVs
     * report a fixed one): no slider, the remote looks as before.
     */
    val volumeLevel: StateFlow<Float?> = combine(usableVolume, volumeOptimistic, ::shownVolume)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** The slider's percentage: the finger's level while dragging, otherwise the TV's real level. */
    val volumeLabelLevel: StateFlow<Float?> = combine(usableVolume, volumeOptimistic, volumeDragging, ::volumeLabel)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private var volumeStaticDetector = VolumeStaticDetector()
    private var volumeStaticCheck: Job? = null
    /** The remote whose levels the detector saw last (a new session starts with a baseline). */
    private var volumeLevelSource: RemoteControl? = null
    /**
     * Steps the TV to the slider's level with Volume Up/Down presses (see VolumeStepper for why not
     * SetVolume). One per session: the learned step size resets with the connection.
     */
    private var volumeStepper = VolumeStepper()
    /** Wakes the stepping loop: new target, new reported level, or a cancel. */
    private val volumeWake = Channel<Unit>(Channel.CONFLATED)
    val nowPlaying: StateFlow<NowPlaying?> = source.flatMapLatest { it?.nowPlaying ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _npStatus = MutableStateFlow<NowPlayingStatus>(NowPlayingStatus.Unpaired)
    val nowPlayingStatus: StateFlow<NowPlayingStatus> = _npStatus.asStateFlow()

    private val _artwork = MutableStateFlow<ImageBitmap?>(null)
    val artwork: StateFlow<ImageBitmap?> = _artwork.asStateFlow()

    private val _apps = MutableStateFlow<AppsState>(AppsState.Idle)
    val apps: StateFlow<AppsState> = _apps.asStateFlow()

    private val _errors = MutableSharedFlow<CoreError>(extraBufferCapacity = 4)
    val errors: SharedFlow<CoreError> = _errors.asSharedFlow()

    var deviceId: String? = null
        private set

    private var sessionJob: Job? = null
    private var npJob: Job? = null
    private var textJob: Job? = null

    /** True while the remote screen is started (visible). */
    private var foreground = false
    /** Closes the session a while after the screen stops (phone locked, app in background). */
    private var idleCloseJob: Job? = null
    /** The session was closed because the screen was stopped; [onForeground] reconnects it. */
    private var suspended = false
    /** Automatic reconnects since the last successful connect; capped so a dead TV doesn't loop. */
    private var autoRetries = 0
    private val touches = Channel<PadTouch>(Channel.UNLIMITED)

    init {
        // Touch events go out strictly in order, one at a time.
        viewModelScope.launch {
            var reported = false
            for (t in touches) {
                val r = remote.value ?: continue
                try {
                    r.touch(t.phase, t.x, t.y, t.atMs * 1_000_000)
                    reported = false
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    if (!reported) _errors.tryEmit(classifyError(t))
                    reported = true
                }
            }
        }
        // Volume slider: the TV's level feeds the stepper; one loop sends its presses in order.
        // Everything runs on the main thread, so the stepper needs no locking.
        viewModelScope.launch {
            reportedVolume.collect {
                volumeStepper.onLevel(it, SystemClock.uptimeMillis())
                val rc = remote.value
                if (rc !== volumeLevelSource) {
                    volumeLevelSource = rc
                    volumeStaticDetector.newSession()
                }
                applyVolumeChange(volumeStaticDetector.onLevel(it))
                volumeWake.trySend(Unit)
            }
        }
        // The TV announced its volume capabilities (AirPlay link): remember them for this TV.
        viewModelScope.launch {
            volumeCapabilities.collect { caps -> setVolumeMark(volumeMarkAfter(volumeMark.value, caps)) }
        }
        viewModelScope.launch {
            var idle = true
            while (true) {
                val action = volumeStepper.next(SystemClock.uptimeMillis())
                if (action != VolumeStepper.Action.Done) idle = false
                when (action) {
                    is VolumeStepper.Action.Press -> {
                        val r = remote.value
                        if (r == null) {
                            volumeStepper.cancel()
                        } else {
                            try {
                                r.press(if (action.up) RemoteKey.VOLUME_UP else RemoteKey.VOLUME_DOWN)
                                volumeStepper.pressDone(SystemClock.uptimeMillis())
                                volumePressAcked(action.up)
                            } catch (t: Throwable) {
                                if (t is CancellationException) throw t
                                android.util.Log.w("HearthRemote", "volume step failed", t)
                                volumeStepper.cancel()
                            }
                        }
                    }
                    is VolumeStepper.Action.Wait ->
                        withTimeoutOrNull(action.untilMs - SystemClock.uptimeMillis()) { volumeWake.receive() }
                    VolumeStepper.Action.Done -> {
                        if (!idle) {
                            idle = true
                            android.util.Log.d(
                                "HearthRemote",
                                "volume steps: ${volumeStepper.stopReason} after ${volumeStepper.presses} presses, step ${volumeStepper.step}",
                            )
                        }
                        // Settled (or stopped): once the finger is up, show where the TV really is.
                        if (!volumeDragging.value) volumeOptimistic.value = null
                        volumeWake.receive()
                    }
                }
            }
        }
        // Artwork follows the item's artwork id.
        viewModelScope.launch {
            nowPlaying.map { it?.artworkId }.distinctUntilChanged().collectLatest { id ->
                _artwork.value = null
                val s = source.value
                if (id != null && s != null) _artwork.value = loadArtwork(s)
            }
        }
    }

    /** Connects to [id] unless this session already belongs to it. */
    fun open(id: String) {
        if (deviceId == id && !suspended && _status.value !is RemoteStatus.Failed) return
        close()
        deviceId = id
        connect()
    }

    fun reconnect() {
        close(keepId = true)
        connect()
    }

    /**
     * The remote screen became visible (app opened, phone unlocked). Cancels a pending idle close and
     * reconnects whatever dropped while the phone was locked: the whole session, or only now playing.
     */
    fun onForeground() {
        foreground = true
        idleCloseJob?.cancel()
        idleCloseJob = null
        if (deviceId == null) return
        val remoteDead = remote.value?.connectionState?.value is ConnectionState.Disconnected
        val st = _status.value
        when {
            suspended || remoteDead || (st is RemoteStatus.Failed && st.error.isTransient()) -> {
                autoRetries = 0
                reconnect()
            }
            _npStatus.value.let { it is NowPlayingStatus.Failed && it.error.isTransient() } -> reconnectNowPlaying()
        }
    }

    /**
     * The remote screen stopped (phone locked, other app). Android may cut the sockets of a locked
     * phone without either side noticing, so the session is closed cleanly after [IDLE_CLOSE_MS]
     * and reopened by [onForeground]; a quick app switch keeps it.
     */
    fun onBackground() {
        foreground = false
        idleCloseJob?.cancel()
        idleCloseJob = viewModelScope.launch {
            delay(IDLE_CLOSE_MS)
            if (!foreground && deviceId != null) {
                close(keepId = true)
                suspended = true
            }
        }
    }

    private fun CoreError.isTransient() =
        this == CoreError.CONNECTION_LOST || this == CoreError.TIMEOUT || this == CoreError.UNREACHABLE || this == CoreError.UNKNOWN

    /** Connection dropped while visible: one quiet retry before showing the error with Reconnect. */
    private fun autoReconnect(nowPlayingOnly: Boolean) {
        if (!foreground || autoRetries >= MAX_AUTO_RETRIES) return
        autoRetries++
        viewModelScope.launch {
            delay(AUTO_RETRY_DELAY_MS)
            if (!foreground) return@launch
            if (nowPlayingOnly) reconnectNowPlaying() else reconnect()
        }
    }

    private fun reconnectNowPlaying() {
        val id = deviceId ?: return
        val entry = container.entry(id) ?: return
        val apCreds = entry.saved?.airPlayCredentials ?: return
        val job = sessionJob ?: return
        npJob?.cancel()
        source.value?.let { runCatching { it.close() } }
        source.value = null
        npJob = viewModelScope.launch(job) { connectNowPlaying(entry.host, entry.airPlayPort ?: DEFAULT_AIRPLAY_PORT, apCreds) }
    }

    private fun connect() {
        val id = deviceId ?: return
        val entry = container.entry(id)
        val creds = entry?.saved?.companionCredentials
        if (entry == null || creds == null) {
            _status.value = RemoteStatus.NotPaired
            return
        }
        _status.value = RemoteStatus.Connecting
        suspended = false
        val mark = container.store.volumeMark(id)
        volumeMark.value = mark
        volumeStaticDetector = VolumeStaticDetector(mark == VolumeMark.STATIC_SEEN)
        sessionJob = viewModelScope.launch {
            val backend = backendFor(entry.host)
            val rc = try {
                withTimeout(CONNECT_TIMEOUT_MS) {
                    backend.connectRemote(entry.host, entry.companionPort ?: DEFAULT_COMPANION_PORT, HapCredentials.parse(creds), container.clientName)
                }
            } catch (t: Throwable) {
                if (t is CancellationException && t !is TimeoutCancellationException) throw t
                _status.value = RemoteStatus.Failed(classifyError(t, duringPairVerify = true))
                return@launch
            }
            remote.value = rc
            _status.value = RemoteStatus.Connected
            autoRetries = 0

            // Now playing in parallel; its failure never affects the remote.
            val apCreds = entry.saved.airPlayCredentials
            if (apCreds != null) {
                npJob = launch { connectNowPlaying(entry.host, entry.airPlayPort ?: DEFAULT_AIRPLAY_PORT, apCreds) }
            } else {
                _npStatus.value = NowPlayingStatus.Unpaired
            }

            rc.connectionState.collect { cs ->
                if (cs is ConnectionState.Disconnected && remote.value === rc) {
                    _status.value = RemoteStatus.Failed(CoreError.CONNECTION_LOST)
                    autoReconnect(nowPlayingOnly = false)
                }
            }
        }
    }

    private suspend fun connectNowPlaying(host: String, port: Int, creds: String) {
        _npStatus.value = NowPlayingStatus.Connecting
        val s = try {
            withTimeout(CONNECT_TIMEOUT_MS) {
                backendFor(host).connectNowPlaying(host, port, HapCredentials.parse(creds), container.clientName)
            }
        } catch (t: Throwable) {
            if (t is CancellationException && t !is TimeoutCancellationException) throw t
            android.util.Log.w("HearthRemote", "now playing connect failed", t)
            _npStatus.value = NowPlayingStatus.Failed(classifyAirPlayError(t, duringPairVerify = true))
            return
        }
        source.value = s
        _npStatus.value = NowPlayingStatus.Connected
        s.connectionState.collect { cs ->
            if (cs is ConnectionState.Disconnected && source.value === s) {
                _npStatus.value = NowPlayingStatus.Failed(CoreError.CONNECTION_LOST)
                // The remote itself still works: only retry now playing, and only if the remote is up.
                if (remote.value?.connectionState?.value !is ConnectionState.Disconnected) autoReconnect(nowPlayingOnly = true)
            }
        }
    }

    private suspend fun loadArtwork(s: NowPlayingSource): ImageBitmap? = withContext(Dispatchers.Default) {
        try {
            val bytes = s.artwork(ARTWORK_PX) ?: return@withContext null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            null
        }
    }

    /** Runs [block] on the remote; a failure is reported once as a snackbar event. */
    private fun send(block: suspend (RemoteControl) -> Unit) {
        val r = remote.value
        if (r == null) {
            _errors.tryEmit(CoreError.CONNECTION_LOST)
            return
        }
        viewModelScope.launch {
            try {
                block(r)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _errors.tryEmit(classifyError(t))
            }
        }
    }

    fun press(key: RemoteKey, type: PressType = PressType.TAP) {
        val volume = key == RemoteKey.VOLUME_UP || key == RemoteKey.VOLUME_DOWN
        if (volume) stopVolumeStepping()
        send {
            it.press(key, type)
            if (volume && type == PressType.TAP) volumePressAcked(key == RemoteKey.VOLUME_UP)
        }
    }

    /** A Volume Up/Down press went through: watch whether the reported level follows it. */
    private fun volumePressAcked(up: Boolean) {
        val detector = volumeStaticDetector
        detector.onPress(up, SystemClock.uptimeMillis())
        val at = detector.checkAt() ?: return
        volumeStaticCheck?.cancel()
        volumeStaticCheck = viewModelScope.launch {
            delay(at - SystemClock.uptimeMillis())
            if (detector === volumeStaticDetector) applyVolumeChange(detector.check(SystemClock.uptimeMillis()))
        }
    }

    /** The level was seen moving (slider may appear) or not following presses (hidden quietly). */
    private fun applyVolumeChange(change: VolumeStaticDetector.Change?) {
        setVolumeMark(volumeMarkAfter(volumeMark.value, change, volumeCapabilities.value))
    }

    /** Persists this TV's volume mark; if the slider can no longer show, stepping stops. */
    private fun setVolumeMark(mark: VolumeMark) {
        val id = deviceId ?: return
        if (mark == volumeMark.value) return
        android.util.Log.d("HearthRemote", "volume mark ${volumeMark.value} -> $mark")
        container.store.setVolumeMark(id, mark)
        volumeMark.value = mark
        if (!volumeSliderAllowed(volumeCapabilities.value, mark)) stopVolumeStepping()
    }

    fun media(command: MediaCommand) = send { it.media(command) }

    /** Play/pause from the now-playing card: explicit command when the state is known. */
    fun playPause() {
        val np = nowPlaying.value
        when (np?.state) {
            PlaybackState.PLAYING -> media(MediaCommand.PAUSE)
            PlaybackState.PAUSED -> media(MediaCommand.PLAY)
            else -> press(RemoteKey.PLAY_PAUSE)
        }
    }

    /** Touch events carry their real event time (see RemoteControl.touch). */
    fun touch(event: PadTouch) {
        touches.trySend(event)
    }

    /**
     * The volume slider moved: show it at once and step the TV toward it (presses start while the
     * finger is still down and follow it; the stepper limits their rate).
     */
    fun dragVolume(level: Float) {
        if (!volumeSliderAllowed(volumeCapabilities.value, volumeMark.value)) return
        if (!volumeDragging.value) {
            volumeDragging.value = true
            volumeStepper.newGesture()
        }
        volumeOptimistic.value = level
        volumeStepper.retarget(level)
        volumeWake.trySend(Unit)
    }

    /**
     * Finger up: keep the slider at the picked level until the presses are done, then it settles
     * to the TV's reported level (the stepping loop clears the optimistic value).
     */
    fun releaseVolume() {
        val level = volumeOptimistic.value
        volumeDragging.value = false
        if (level == null) return
        volumeStepper.retarget(level)
        volumeWake.trySend(Unit)
    }

    /** −/+ or a volume key: the user took over, stop stepping and show the TV's level. */
    private fun stopVolumeStepping() {
        volumeStepper.cancel()
        volumeDragging.value = false
        volumeOptimistic.value = null
        volumeWake.trySend(Unit)
    }

    fun togglePower() = send { if (power.value == PowerState.ON) it.turnOff() else it.turnOn() }

    fun loadApps(force: Boolean = false) {
        if (!force && _apps.value is AppsState.Loaded) return
        val r = remote.value ?: run { _apps.value = AppsState.Failed(CoreError.CONNECTION_LOST); return }
        _apps.value = AppsState.Loading
        viewModelScope.launch {
            _apps.value = try {
                AppsState.Loaded(withTimeout(CONNECT_TIMEOUT_MS) { r.apps() })
            } catch (t: Throwable) {
                if (t is CancellationException && t !is TimeoutCancellationException) throw t
                AppsState.Failed(classifyError(t))
            }
        }
    }

    fun launch(bundleId: String) = send { it.launch(bundleId) }

    /** Keyboard text, debounced so fast typing sends the final text only. */
    fun setText(text: String) {
        textJob?.cancel()
        textJob = viewModelScope.launch {
            delay(TEXT_DEBOUNCE_MS)
            val r = remote.value ?: return@launch
            try {
                r.setText(text)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _errors.tryEmit(classifyError(t))
            }
        }
    }

    fun clearText() {
        textJob?.cancel()
        send { it.clearText() }
    }

    fun seek(positionSec: Double) {
        val s = source.value ?: return
        viewModelScope.launch {
            try {
                s.seek(positionSec)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _errors.tryEmit(classifyError(t))
            }
        }
    }

    /** Closes both sessions; [keepId] keeps the device for [reconnect]. */
    fun close(keepId: Boolean = false) {
        sessionJob?.cancel()
        sessionJob = null
        npJob = null
        textJob?.cancel()
        remote.value?.let { runCatching { it.close() } }
        source.value?.let { runCatching { it.close() } }
        remote.value = null
        source.value = null
        _artwork.value = null
        _apps.value = AppsState.Idle
        volumeStepper.cancel()
        volumeStepper = VolumeStepper().also { it.onLevel(reportedVolume.value, SystemClock.uptimeMillis()) }
        volumeStaticCheck?.cancel()
        volumeStaticCheck = null
        volumeStaticDetector = VolumeStaticDetector()
        volumeMark.value = VolumeMark.UNKNOWN
        volumeDragging.value = false
        volumeOptimistic.value = null
        _npStatus.value = NowPlayingStatus.Unpaired
        _status.value = RemoteStatus.Connecting
        if (!keepId) deviceId = null
    }

    override fun onCleared() {
        idleCloseJob?.cancel()
        close()
    }

    // Favorites: apps pinned to this TV's remote screen, stored per device in DeviceStore
    // (`store.favorites` is the observable list; these change it for the current device).

    /** Pins [app] for the current TV. [PinResult.Full] means the caller should offer [replacePin]. */
    fun pin(app: LaunchableApp): PinResult {
        val id = deviceId ?: return PinResult.AlreadyPinned
        val result = Favorites.pin(container.store.favoritesOf(id), FavoriteApp(app.bundleId, app.name))
        if (result is PinResult.Pinned) {
            container.store.setFavorites(id, result.list)
            // Pinning shows the user knows the gesture: the hint in the Apps sheet has done its job.
            if (!container.store.settings.value.pinHintDismissed) container.store.updateSettings { it.copy(pinHintDismissed = true) }
        }
        return result
    }

    fun unpin(bundleId: String) {
        val id = deviceId ?: return
        container.store.setFavorites(id, Favorites.unpin(container.store.favoritesOf(id), bundleId))
    }

    /** Full row: replaces the pinned app [oldBundleId] with [app] (which goes to the end of the row). */
    fun replacePin(oldBundleId: String, app: LaunchableApp) {
        val id = deviceId ?: return
        container.store.setFavorites(id, Favorites.replace(container.store.favoritesOf(id), oldBundleId, FavoriteApp(app.bundleId, app.name)))
    }

    /** Keeps the cached names in step with the TV (an app renamed in an update). */
    fun refreshFavoriteNames(apps: List<LaunchableApp>) {
        val id = deviceId ?: return
        val current = container.store.favoritesOf(id)
        val next = Favorites.refreshNames(current, apps.associate { it.bundleId to it.name })
        if (next != current) container.store.setFavorites(id, next)
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 20_000L
        const val TEXT_DEBOUNCE_MS = 150L
        const val ARTWORK_PX = 600
        const val IDLE_CLOSE_MS = 15_000L
        const val AUTO_RETRY_DELAY_MS = 1_000L
        const val MAX_AUTO_RETRIES = 1
    }
}
