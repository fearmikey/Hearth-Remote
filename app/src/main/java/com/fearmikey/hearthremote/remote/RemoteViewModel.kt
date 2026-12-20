package com.fearmikey.hearthremote.remote

import android.app.Application
import android.graphics.BitmapFactory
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
import com.fearmikey.hearthremote.core.api.TouchPhase
import com.fearmikey.hearthremote.core.hap.HapCredentials
import com.fearmikey.hearthremote.tv.CoreError
import com.fearmikey.hearthremote.tv.DEFAULT_AIRPLAY_PORT
import com.fearmikey.hearthremote.tv.DEFAULT_COMPANION_PORT
import com.fearmikey.hearthremote.tv.backendFor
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    private var textJob: Job? = null
    private val touches = Channel<Triple<TouchPhase, Int, Int>>(Channel.UNLIMITED)

    init {
        // Touch events go out strictly in order, one at a time.
        viewModelScope.launch {
            var reported = false
            for ((phase, x, y) in touches) {
                val r = remote.value ?: continue
                try {
                    r.touch(phase, x, y)
                    reported = false
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    if (!reported) _errors.tryEmit(classifyError(t))
                    reported = true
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
        if (deviceId == id && _status.value !is RemoteStatus.Failed) return
        close()
        deviceId = id
        connect()
    }

    fun reconnect() {
        close(keepId = true)
        connect()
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

            // Now playing in parallel; its failure never affects the remote.
            val apCreds = entry.saved.airPlayCredentials
            if (apCreds != null) {
                launch { connectNowPlaying(entry.host, entry.airPlayPort ?: DEFAULT_AIRPLAY_PORT, apCreds) }
            } else {
                _npStatus.value = NowPlayingStatus.Unpaired
            }

            rc.connectionState.collect { cs ->
                if (cs is ConnectionState.Disconnected && remote.value === rc) {
                    _status.value = RemoteStatus.Failed(CoreError.CONNECTION_LOST)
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
            _npStatus.value = NowPlayingStatus.Failed(classifyError(t, duringPairVerify = true))
            return
        }
        source.value = s
        _npStatus.value = NowPlayingStatus.Connected
        s.connectionState.collect { cs ->
            if (cs is ConnectionState.Disconnected && source.value === s) {
                _npStatus.value = NowPlayingStatus.Failed(CoreError.CONNECTION_LOST)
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

    fun touch(phase: TouchPhase, x: Int, y: Int) {
        touches.trySend(Triple(phase, x, y))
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
        textJob?.cancel()
        remote.value?.let { runCatching { it.close() } }
        source.value?.let { runCatching { it.close() } }
        remote.value = null
        source.value = null
        _artwork.value = null
        _apps.value = AppsState.Idle
        _npStatus.value = NowPlayingStatus.Unpaired
        _status.value = RemoteStatus.Connecting
        if (!keepId) deviceId = null
    }

    override fun onCleared() {
        close()
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 20_000L
        const val TEXT_DEBOUNCE_MS = 150L
        const val ARTWORK_PX = 600
    }
}
