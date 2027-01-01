package com.fearmikey.hearthremote.remote

import android.app.Application
import android.os.SystemClock
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fearmikey.hearthremote.appContainer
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
import com.fearmikey.hearthremote.tv.classifyError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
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
 * The remote screen's view of the app-level [RemoteSessionManager] (which owns the Companion
 * [RemoteControl] and the [NowPlayingSource], so a session can outlive the activity). Every core
 * call is wrapped; failures become [RemoteStatus.Failed] or an [errors] event (snackbar), never a
 * crash. The screen calls [open] on entry and [close] when it leaves (the ViewModel outlives the
 * screen).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteViewModel(app: Application) : AndroidViewModel(app) {
    private val container = app.appContainer
    private val sessions = container.sessions

    val status: StateFlow<RemoteStatus> = sessions.status

    private val remote: StateFlow<RemoteControl?> = sessions.remote
    private val source: StateFlow<NowPlayingSource?> = sessions.source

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
     * settling. Null when the TV doesn't report a level: no slider, the remote looks as before.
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

    val nowPlayingStatus: StateFlow<NowPlayingStatus> = sessions.nowPlayingStatus

    val artwork: StateFlow<ImageBitmap?> = sessions.artwork.map { it?.asImageBitmap() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _apps = MutableStateFlow<AppsState>(AppsState.Idle)
    val apps: StateFlow<AppsState> = _apps.asStateFlow()

    private val _errors = sessions.errorEvents
    val errors: SharedFlow<CoreError> = sessions.errors

    val deviceId: String? get() = sessions.deviceId

    private var textJob: Job? = null
    private val glide = TouchGlide()
    private val glideWake = Channel<Unit>(Channel.CONFLATED)

    init {
        // One loop moves the finger on the TV's pad: events go out in order, paced in real time.
        // Everything runs on the main thread, so the glide needs no locking.
        viewModelScope.launch {
            var reported = false
            for (wake in glideWake) {
                while (glide.active) {
                    val t = glide.tick(SystemClock.uptimeMillis())
                    val r = remote.value
                    if (t != null && r != null) try {
                        r.touch(t.phase, t.x, t.y, t.atMs * 1_000_000)
                        reported = false
                    } catch (e: Throwable) {
                        if (e is CancellationException) throw e
                        if (!reported) _errors.tryEmit(classifyError(e))
                        reported = true
                    }
                    delay(TouchGlide.TICK_MS)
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
        // The app list and a pending slider position belong to one session: drop them when the
        // session changes or closes.
        viewModelScope.launch {
            remote.collect {
                _apps.value = AppsState.Idle
                volumeStepper.cancel()
                volumeStepper = VolumeStepper().also { s -> s.onLevel(reportedVolume.value, SystemClock.uptimeMillis()) }
                volumeDragging.value = false
                volumeOptimistic.value = null
                volumeStaticCheck?.cancel()
                volumeStaticCheck = null
                val mark = deviceId?.let { id -> container.store.volumeMark(id) } ?: VolumeMark.UNKNOWN
                volumeMark.value = mark
                volumeStaticDetector = VolumeStaticDetector(mark == VolumeMark.STATIC_SEEN)
            }
        }
    }

    /** Connects to [id] unless the session already belongs to it (a live session is reused). */
    fun open(id: String) = sessions.open(id)

    fun reconnect() = sessions.reconnect()

    /**
     * The remote screen became visible (app opened, phone unlocked). Takes the session back from the
     * notification service, cancels a pending idle close and reconnects whatever dropped.
     */
    fun onForeground() = sessions.onForeground()

    /**
     * The remote screen stopped (phone locked, other app). The session is closed after a grace
     * period and reopened by [onForeground], or kept by the notification service (setting).
     */
    fun onBackground() = sessions.onBackground()

    /** Runs [block] on the remote; a failure is reported once as a snackbar event. */
    private fun send(block: suspend (RemoteControl) -> Unit) = sessions.send(block)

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

    /** A finger on the touchpad; [glide] turns it into paced touch events for the TV. */
    fun swipe(input: SwipeInput) {
        when (input) {
            is SwipeInput.Begin -> glide.begin(input.dxDp, input.dyDp, input.unitsPerDp, SystemClock.uptimeMillis())
            is SwipeInput.Drag -> glide.drag(input.dxDp, input.dyDp)
            SwipeInput.Release -> glide.release()
        }
        glideWake.trySend(Unit)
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
        textJob?.cancel()
        _apps.value = AppsState.Idle
        volumeStepper.cancel()
        volumeDragging.value = false
        volumeOptimistic.value = null
        sessions.close(keepId)
    }

    override fun onCleared() {
        // The activity is gone for good: the session manager decides (idle close, or the
        // notification service keeps it), so nothing is closed here.
        textJob?.cancel()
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
    }
}
