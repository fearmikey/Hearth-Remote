package com.fearmikey.hearthremote.remote

import android.app.Application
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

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
    private val sessions = app.appContainer.sessions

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
        // The app list belongs to one session: drop it when the session changes or closes.
        viewModelScope.launch {
            remote.collect { _apps.value = AppsState.Idle }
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

    fun press(key: RemoteKey, type: PressType = PressType.TAP) = send { it.press(key, type) }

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
        sessions.close(keepId)
    }

    override fun onCleared() {
        // The activity is gone for good: the session manager decides (idle close, or the
        // notification service keeps it), so nothing is closed here.
        textJob?.cancel()
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 20_000L
        const val TEXT_DEBOUNCE_MS = 150L
    }
}
