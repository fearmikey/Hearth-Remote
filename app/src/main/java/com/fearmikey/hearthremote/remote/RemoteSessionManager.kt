package com.fearmikey.hearthremote.remote

import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import com.fearmikey.hearthremote.AppContainer
import com.fearmikey.hearthremote.core.api.ConnectionState
import com.fearmikey.hearthremote.core.api.KeyboardState
import com.fearmikey.hearthremote.core.api.MediaCommand
import com.fearmikey.hearthremote.core.api.NowPlaying
import com.fearmikey.hearthremote.core.api.NowPlayingSource
import com.fearmikey.hearthremote.core.api.PlaybackState
import com.fearmikey.hearthremote.core.api.PowerState
import com.fearmikey.hearthremote.core.api.PressType
import com.fearmikey.hearthremote.core.api.RemoteControl
import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.core.hap.HapCredentials
import com.fearmikey.hearthremote.outside.NowPlayingLink
import com.fearmikey.hearthremote.outside.OutsideConnection
import com.fearmikey.hearthremote.outside.RemoteSessionService
import com.fearmikey.hearthremote.outside.TvActivity
import com.fearmikey.hearthremote.outside.showCardOnLeave
import com.fearmikey.hearthremote.outside.tvActivity
import com.fearmikey.hearthremote.tv.CoreError
import com.fearmikey.hearthremote.tv.DEFAULT_AIRPLAY_PORT
import com.fearmikey.hearthremote.tv.DEFAULT_COMPANION_PORT
import com.fearmikey.hearthremote.tv.TvEntry
import com.fearmikey.hearthremote.tv.backendFor
import com.fearmikey.hearthremote.tv.classifyAirPlayError
import com.fearmikey.hearthremote.tv.classifyError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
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

/**
 * The one remote session of the process: the Companion [RemoteControl] plus, with AirPlay
 * credentials, a [NowPlayingSource]. Held by [AppContainer] so it can outlive the activity:
 * [RemoteViewModel] delegates to it while the remote screen is open, and [RemoteSessionService]
 * keeps it (with a media notification) after the user leaves the app, when the "Remote in
 * notification" setting is on. Everything runs on the main thread, like the ViewModel did.
 *
 * Lifetime: the screen reports [onForeground]/[onBackground]; the app reports its own visibility
 * through [activityCallbacks]. Remote screen visible -> session open. Screen gone but the app
 * visible (e.g. Settings) -> closed after [IDLE_CLOSE_MS]. App in the background -> kept by the
 * service (with its notification card) when allowed and something plays ([canKeepAlive]), else
 * closed after [IDLE_CLOSE_MS]. Once the card is gone it doesn't come back until the app has been
 * in the foreground again ([cardSpent]). A session closed that way is [suspended] and reopened by
 * [onForeground].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteSessionManager(private val app: Application, private val container: AppContainer) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _status = MutableStateFlow<RemoteStatus>(RemoteStatus.Connecting)
    val status: StateFlow<RemoteStatus> = _status.asStateFlow()

    private val _remote = MutableStateFlow<RemoteControl?>(null)
    val remote: StateFlow<RemoteControl?> = _remote.asStateFlow()
    private val _source = MutableStateFlow<NowPlayingSource?>(null)
    val source: StateFlow<NowPlayingSource?> = _source.asStateFlow()

    val power: StateFlow<PowerState> = _remote.flatMapLatest { it?.power ?: flowOf(PowerState.UNKNOWN) }
        .stateIn(scope, SharingStarted.Eagerly, PowerState.UNKNOWN)
    val keyboard: StateFlow<KeyboardState> = _remote.flatMapLatest { it?.keyboard ?: flowOf(KeyboardState()) }
        .stateIn(scope, SharingStarted.Eagerly, KeyboardState())
    val volumeControl: StateFlow<Boolean?> = _remote.flatMapLatest { it?.volumeControl ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)
    val nowPlaying: StateFlow<NowPlaying?> = _source.flatMapLatest { it?.nowPlaying ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val _npStatus = MutableStateFlow<NowPlayingStatus>(NowPlayingStatus.Unpaired)
    val nowPlayingStatus: StateFlow<NowPlayingStatus> = _npStatus.asStateFlow()

    private val _artwork = MutableStateFlow<Bitmap?>(null)
    val artwork: StateFlow<Bitmap?> = _artwork.asStateFlow()

    /** Command failures (snackbar on the remote screen). */
    internal val errorEvents = MutableSharedFlow<CoreError>(extraBufferCapacity = 4)
    val errors: SharedFlow<CoreError> = errorEvents.asSharedFlow()

    private val _deviceId = MutableStateFlow<String?>(null)
    val deviceIdFlow: StateFlow<String?> = _deviceId.asStateFlow()
    val deviceId: String? get() = _deviceId.value

    /** True while [RemoteSessionService] holds the session (app in the background). */
    private val _keptAlive = MutableStateFlow(false)
    val keptAlive: StateFlow<Boolean> = _keptAlive.asStateFlow()

    /** True while any activity of the app is started: the notification card is never shown then. */
    private val _appForeground = MutableStateFlow(false)
    val appForeground: StateFlow<Boolean> = _appForeground.asStateFlow()

    private var sessionJob: Job? = null
    private var npJob: Job? = null

    /** True while the remote screen is started (visible). */
    private var screenVisible = false
    /** True while any activity of the app is started. */
    private var appVisible = false
    private var startedActivities = 0
    private var idleCloseJob: Job? = null
    /** The session was closed because nobody was looking; [onForeground] reconnects it. */
    private var suspended = false
    /** Automatic reconnects since the last successful connect; capped so a dead TV doesn't loop. */
    private var autoRetries = 0
    /** The card was shown and removed since the app was last in the foreground: don't show it again. */
    private var cardSpent = false

    init {
        // Artwork follows the item's artwork id.
        scope.launch {
            nowPlaying.map { it?.artworkId }.distinctUntilChanged().collectLatest { id ->
                _artwork.value = null
                val s = _source.value
                if (id != null && s != null) _artwork.value = loadArtwork(s)
            }
        }
    }

    /** App visibility from activity start/stop (a configuration change is not a trip to the background). */
    val activityCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            startedActivities++
            if (!appVisible) {
                appVisible = true
                _appForeground.value = true
                cardSpent = false
                reevaluate()
            }
        }
        override fun onActivityStopped(activity: Activity) {
            startedActivities = (startedActivities - 1).coerceAtLeast(0)
            if (startedActivities == 0 && !activity.isChangingConfigurations) {
                appVisible = false
                _appForeground.value = false
                reevaluate()
            }
        }
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    /** Connects to [id] unless this session already belongs to it (a live session is reused as is). */
    fun open(id: String) {
        // The tile, widget and shortcut order follow the TV used last.
        container.store.setLastDevice(id)
        if (deviceId == id && !suspended && _status.value !is RemoteStatus.Failed) return
        close()
        _deviceId.value = id
        connect()
    }

    fun reconnect() {
        close(keepId = true)
        connect()
    }

    /**
     * The remote screen became visible (app opened, phone unlocked). Takes the session back from the
     * service, cancels a pending idle close and reconnects whatever dropped meanwhile.
     */
    fun onForeground() {
        screenVisible = true
        cardSpent = false
        reevaluate()
        if (deviceId == null) return
        val remoteDead = _remote.value?.connectionState?.value is ConnectionState.Disconnected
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
     * The remote screen stopped (phone locked, other app, another screen). Android may cut the
     * sockets of a locked phone without either side noticing, so unless the service keeps it the
     * session is closed cleanly after [IDLE_CLOSE_MS] and reopened by [onForeground].
     */
    fun onBackground() {
        screenVisible = false
        reevaluate()
    }

    private fun reevaluate() {
        if (screenVisible) {
            cancelIdleClose()
            _keptAlive.value = false
            return
        }
        if (deviceId == null || suspended) return
        if (!appVisible && !_keptAlive.value && canKeepAlive()) {
            cancelIdleClose()
            startKeepAlive()
            return
        }
        if (_keptAlive.value && appVisible) _keptAlive.value = false
        if (!_keptAlive.value) scheduleIdleClose()
    }

    /**
     * Setting on, something plays or is loaded ([showCardOnLeave]), the card wasn't already removed
     * since the app was last open, and the notification can be shown (no foreground service
     * without one).
     */
    private fun canKeepAlive(): Boolean {
        if (!container.store.settings.value.notificationRemote || cardSpent) return false
        if (!showCardOnLeave(appVisible, tvActivity())) return false
        val nm = app.getSystemService(NotificationManager::class.java) ?: return false
        return nm.areNotificationsEnabled()
    }

    /** What the TV is doing, for the notification card (see [tvActivity]). */
    fun tvActivity(): TvActivity {
        val conn = when (_status.value) {
            RemoteStatus.Connected -> if (power.value == PowerState.OFF) OutsideConnection.ASLEEP else OutsideConnection.CONNECTED
            RemoteStatus.Connecting -> OutsideConnection.CONNECTING
            else -> OutsideConnection.DISCONNECTED
        }
        val link = when (_npStatus.value) {
            NowPlayingStatus.Unpaired -> NowPlayingLink.UNPAIRED
            NowPlayingStatus.Connecting -> NowPlayingLink.CONNECTING
            NowPlayingStatus.Connected -> NowPlayingLink.CONNECTED
            is NowPlayingStatus.Failed -> NowPlayingLink.FAILED
        }
        return tvActivity(conn, power.value, link, nowPlaying.value.takeIf { link == NowPlayingLink.CONNECTED })
    }

    private fun startKeepAlive() {
        _keptAlive.value = true
        try {
            app.startForegroundService(Intent(app, RemoteSessionService::class.java).setAction(RemoteSessionService.ACTION_KEEP))
        } catch (t: Throwable) {
            // ForegroundServiceStartNotAllowedException (Android 12+) or a SecurityException: old behavior.
            android.util.Log.w("HearthRemote", "can't keep the session in the background", t)
            _keptAlive.value = false
            scheduleIdleClose()
        }
    }

    /**
     * For a widget/notification command with no live session (the service is already in the
     * foreground): connect to [id] and let the service hold it. False when [id] isn't paired.
     */
    fun openKeptAlive(id: String): Boolean {
        val creds = container.entry(id)?.saved?.companionCredentials ?: return false
        if (creds.isEmpty()) return false
        cancelIdleClose()
        if (!screenVisible) _keptAlive.value = true
        open(id)
        return true
    }

    /**
     * The service is ending (Disconnect, card removed, notification permission gone). [close]
     * closes the session too; the remote screen reconnects when it is opened again. Otherwise the
     * session follows the normal background rule (closed after [IDLE_CLOSE_MS]); the card doesn't
     * come back until the app has been in the foreground again.
     */
    fun endKeepAlive(close: Boolean) {
        _keptAlive.value = false
        if (screenVisible) return
        if (!appVisible) cardSpent = true
        if (close && deviceId != null) {
            close(keepId = true)
            suspended = true
        } else {
            reevaluate()
        }
    }

    private fun scheduleIdleClose() {
        if (idleCloseJob?.isActive == true) return
        idleCloseJob = scope.launch {
            delay(IDLE_CLOSE_MS)
            if (!screenVisible && !_keptAlive.value && deviceId != null) {
                close(keepId = true)
                suspended = true
            }
        }
    }

    private fun cancelIdleClose() {
        idleCloseJob?.cancel()
        idleCloseJob = null
    }

    private fun CoreError.isTransient() =
        this == CoreError.CONNECTION_LOST || this == CoreError.TIMEOUT || this == CoreError.UNREACHABLE || this == CoreError.UNKNOWN

    /** Connection dropped while in use: one quiet retry before showing the error with Reconnect. */
    private fun autoReconnect(nowPlayingOnly: Boolean) {
        if (!inUse() || autoRetries >= MAX_AUTO_RETRIES) return
        autoRetries++
        scope.launch {
            delay(AUTO_RETRY_DELAY_MS)
            if (!inUse()) return@launch
            if (nowPlayingOnly) reconnectNowPlaying() else reconnect()
        }
    }

    private fun inUse() = screenVisible || _keptAlive.value

    private fun reconnectNowPlaying() {
        val id = deviceId ?: return
        val entry = container.entry(id) ?: return
        val apCreds = entry.saved?.airPlayCredentials ?: return
        val job = sessionJob ?: return
        npJob?.cancel()
        _source.value?.let { runCatching { it.close() } }
        _source.value = null
        npJob = scope.launch(job) { connectNowPlaying(entry.host, entry.airPlayPort ?: DEFAULT_AIRPLAY_PORT, apCreds) }
    }

    private fun connect() {
        val id = deviceId ?: return
        val saved = container.entry(id)
        val creds = saved?.saved?.companionCredentials
        if (saved == null || creds == null) {
            _status.value = RemoteStatus.NotPaired
            return
        }
        _status.value = RemoteStatus.Connecting
        suspended = false
        sessionJob = scope.launch {
            var entry: TvEntry = saved
            val rc = try {
                try {
                    connectRemote(entry, creds)
                } catch (t: Throwable) {
                    if (t is CancellationException && t !is TimeoutCancellationException) throw t
                    val error = classifyError(t, duringPairVerify = true)
                    if (error != CoreError.UNREACHABLE && error != CoreError.TIMEOUT) throw t
                    // The TV may have a new address or port since it was last seen.
                    entry = container.movedEntry(entry) ?: throw t
                    connectRemote(entry, creds)
                }
            } catch (t: Throwable) {
                if (t is CancellationException && t !is TimeoutCancellationException) throw t
                _status.value = RemoteStatus.Failed(classifyError(t, duringPairVerify = true))
                return@launch
            }
            _remote.value = rc
            _status.value = RemoteStatus.Connected
            autoRetries = 0

            // Now playing in parallel; its failure never affects the remote.
            val apCreds = entry.saved?.airPlayCredentials
            if (apCreds != null) {
                val target = entry
                npJob = launch { connectNowPlaying(target.host, target.airPlayPort ?: DEFAULT_AIRPLAY_PORT, apCreds) }
            } else {
                _npStatus.value = NowPlayingStatus.Unpaired
            }

            rc.connectionState.collect { cs ->
                if (cs is ConnectionState.Disconnected && _remote.value === rc) {
                    _status.value = RemoteStatus.Failed(CoreError.CONNECTION_LOST)
                    autoReconnect(nowPlayingOnly = false)
                }
            }
        }
    }

    private suspend fun connectRemote(entry: TvEntry, creds: String): RemoteControl = withTimeout(CONNECT_TIMEOUT_MS) {
        backendFor(entry.host).connectRemote(
            entry.host, entry.companionPort ?: DEFAULT_COMPANION_PORT, HapCredentials.parse(creds), container.clientName,
        )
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
        _source.value = s
        _npStatus.value = NowPlayingStatus.Connected
        s.connectionState.collect { cs ->
            if (cs is ConnectionState.Disconnected && _source.value === s) {
                _npStatus.value = NowPlayingStatus.Failed(CoreError.CONNECTION_LOST)
                // The remote itself still works: only retry now playing, and only if the remote is up.
                if (_remote.value?.connectionState?.value !is ConnectionState.Disconnected) autoReconnect(nowPlayingOnly = true)
            }
        }
    }

    private suspend fun loadArtwork(s: NowPlayingSource): Bitmap? = withContext(Dispatchers.Default) {
        try {
            val bytes = s.artwork(ARTWORK_PX) ?: return@withContext null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            null
        }
    }

    /** Runs [block] on the remote; a failure is reported once as an [errors] event. */
    fun send(block: suspend (RemoteControl) -> Unit) {
        val r = _remote.value
        if (r == null) {
            errorEvents.tryEmit(CoreError.CONNECTION_LOST)
            return
        }
        scope.launch {
            try {
                block(r)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                errorEvents.tryEmit(classifyError(t))
            }
        }
    }

    fun press(key: RemoteKey, type: PressType = PressType.TAP) = send { it.press(key, type) }

    fun media(command: MediaCommand) = send { it.media(command) }

    /** Play/pause: explicit command when the state is known, else the Play/Pause key. */
    fun playPause() {
        when (nowPlaying.value?.state) {
            PlaybackState.PLAYING -> media(MediaCommand.PAUSE)
            PlaybackState.PAUSED -> media(MediaCommand.PLAY)
            else -> press(RemoteKey.PLAY_PAUSE)
        }
    }

    /** Closes both sessions; [keepId] keeps the device for [reconnect]. */
    fun close(keepId: Boolean = false) {
        sessionJob?.cancel()
        sessionJob = null
        npJob = null
        _remote.value?.let { runCatching { it.close() } }
        _source.value?.let { runCatching { it.close() } }
        _remote.value = null
        _source.value = null
        _artwork.value = null
        _npStatus.value = NowPlayingStatus.Unpaired
        _status.value = RemoteStatus.Connecting
        if (!keepId) _deviceId.value = null
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 20_000L
        const val ARTWORK_PX = 600
        const val IDLE_CLOSE_MS = 15_000L
        const val AUTO_RETRY_DELAY_MS = 1_000L
        const val MAX_AUTO_RETRIES = 1
    }
}
