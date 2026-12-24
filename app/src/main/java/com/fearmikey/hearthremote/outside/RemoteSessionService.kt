package com.fearmikey.hearthremote.outside

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.appContainer
import com.fearmikey.hearthremote.core.api.PowerState
import com.fearmikey.hearthremote.remote.NowPlayingStatus
import com.fearmikey.hearthremote.remote.RemoteStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import android.widget.Toast
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * Keeps the remote session ([com.fearmikey.hearthremote.remote.RemoteSessionManager]) alive after
 * the user leaves the app (setting "Remote in notification"): a foreground service of type
 * connectedDevice with a media-style notification and a framework [MediaSession], so the
 * notification shade and the lock screen show the TV (and what's playing) with Previous /
 * Play-Pause / Next / Disconnect. The session's [VolumeProvider] sends the phone's volume keys to the
 * TV while the TV can change its volume and the "volume keys" setting is on.
 *
 * Started only when the user leaves the app while something plays or is loaded (see
 * [showCardOnLeave]); never shown while the app is in the foreground. Stops itself (removing the
 * card) on Disconnect, when the app comes back to the foreground (the activity reuses the
 * session), and by [CardTimer]: TV asleep at once, paused for 10 minutes, connection lost for
 * good, and playback stopped / no title after a grace period (15 s, or 30 s after Next / Previous /
 * Play-Pause from here), since the TV reports stopped for a moment between two items; meanwhile the
 * card shows the last item as loading ([graceContent]). It then doesn't come back by itself: the
 * session follows the normal background rule and the card reappears the next time the user leaves
 * the app during playback.
 */
class RemoteSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sessions by lazy { appContainer.sessions }
    private lateinit var mediaSession: MediaSession
    private lateinit var cardTimer: CardTimer
    private var started = false
    private var stopping = false
    private var remoteVolume: Boolean? = null
    private var lastShown: List<Any?>? = null
    private var widgetJob: kotlinx.coroutines.Job? = null
    /** Re-checks the card at [CardTimer.nextDeadline] (the 10 s tick alone would be late for the grace period). */
    private var deadlineJob: kotlinx.coroutines.Job? = null
    private var scheduledDeadline: Long? = null
    /** What the card showed last while something played or was loaded: kept during the grace period. */
    private var lastLoaded: OutsideContent? = null

    private val volumeProvider = object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 100, 50) {
        override fun onAdjustVolume(direction: Int) {
            volumeDirectionToAction(direction)?.let(::perform)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
        cardTimer = CardTimer(SystemClock::elapsedRealtime, pauseMs = pauseTimeoutMs())
        mediaSession = MediaSession(this, "HearthRemote").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = perform(OutsideAction.PLAY_PAUSE)
                override fun onPause() = perform(OutsideAction.PLAY_PAUSE)
                override fun onSkipToNext() = perform(OutsideAction.NEXT)
                override fun onSkipToPrevious() = perform(OutsideAction.PREVIOUS)
                override fun onCustomAction(action: String, extras: android.os.Bundle?) {
                    if (action == CUSTOM_DISCONNECT) perform(OutsideAction.DISCONNECT)
                }
            })
            isActive = true
        }
        scope.launch {
            merge(
                sessions.status.map { }, sessions.nowPlaying.map { }, sessions.nowPlayingStatus.map { },
                sessions.artwork.map { }, sessions.power.map { }, sessions.volumeControl.map { },
                sessions.deviceIdFlow.map { }, appContainer.store.settings.map { }, sessions.appForeground.map { },
            ).collect { refresh() }
        }
        // The app came back (or the manager let go): hand the session over, don't close it.
        scope.launch {
            sessions.keptAlive.drop(1).filter { !it }.collect { stop(close = false) }
        }
        scope.launch {
            while (true) {
                delay(POLICY_TICK_MS)
                checkPolicy()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService() requires startForeground() soon, whatever the action.
        goForeground()
        val action = intent?.action
        val widgetDevice = LaunchIntents.deviceIdOf(intent)
        val outside = outsideActionFor(action)
        when {
            action == ACTION_KEEP -> if (!sessions.keptAlive.value) stop(close = false) else checkPolicy()
            outside != null && widgetDevice != null -> fromWidget(widgetDevice, outside)
            outside != null -> perform(outside)
            !sessions.keptAlive.value -> stop(close = false)
        }
        return START_NOT_STICKY
    }

    /**
     * A widget button for [deviceId]: sent right away on a live session, else after connecting with
     * the saved pairing. A moment later the card follows the usual rules (it stays only while
     * something plays, see [CardTimer]); without a visible notification (notifications off, or the
     * setting off) the service lets go and the session closes after the normal grace period. The
     * widget never needs the service to stay up while idle.
     */
    private fun fromWidget(deviceId: String, action: OutsideAction) {
        val name = appContainer.entry(deviceId)?.name ?: getString(R.string.app_name)
        val live = sessions.deviceId == deviceId && sessions.status.value == RemoteStatus.Connected
        if (!live && !sessions.openKeptAlive(deviceId)) {
            giveUp(getString(R.string.widget_not_paired, name), deviceId)
            return
        }
        widgetJob?.cancel()
        widgetJob = scope.launch {
            val st = withTimeoutOrNull(WIDGET_CONNECT_MS) {
                sessions.status.first { it == RemoteStatus.Connected || it is RemoteStatus.Failed || it == RemoteStatus.NotPaired }
            }
            if (st != RemoteStatus.Connected) {
                giveUp(getString(R.string.widget_unreachable, name), deviceId)
                return@launch
            }
            perform(action)
            delay(WIDGET_LINGER_MS)
            val visible = getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true &&
                appContainer.store.settings.value.notificationRemote
            widgetJob = null
            if (!visible || !sessions.keptAlive.value) stop(close = false) else checkPolicy()
        }
    }

    /** Short toast, then the app (the remote shows the error with Reconnect / Pair). */
    private fun giveUp(message: String, deviceId: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        runCatching { startActivity(LaunchIntents.openRemote(this, deviceId)) }
        stop(close = sessions.deviceId == deviceId)
    }

    private fun goForeground() {
        if (started) return
        try {
            val n = buildNotification()
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(NOTIFICATION_ID, n)
            started = true
        } catch (t: Throwable) {
            android.util.Log.w("HearthRemote", "foreground service not allowed", t)
            sessions.endKeepAlive(close = false)
            stopSelf()
        }
    }

    private fun perform(action: OutsideAction) {
        val np = sessions.nowPlaying.value.takeIf { sessions.nowPlayingStatus.value == NowPlayingStatus.Connected }
        // The TV is about to switch items (or start / stop): give the card time to see the new one.
        if (isTransport(action)) cardTimer.onCommand()
        when (val cmd = commandFor(action, np?.state)) {
            TvCommand.Disconnect -> stop(close = true)
            is TvCommand.Media -> sessions.media(cmd.command)
            is TvCommand.Key -> sessions.press(cmd.key)
        }
    }

    private fun stop(close: Boolean) {
        if (stopping) return
        stopping = true
        sessions.endKeepAlive(close)
        stopForeground(STOP_FOREGROUND_REMOVE)
        // Drops the Quick Settings / lock-screen player right away too.
        mediaSession.isActive = false
        stopSelf()
    }

    /** [CARD_PAUSE_MS]; debug builds can shorten it for testing with files/debug_card_pause_ms (run-as). */
    private fun pauseTimeoutMs(): Long {
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return CARD_PAUSE_MS
        return runCatching { java.io.File(filesDir, "debug_card_pause_ms").readText().trim().toLong() }.getOrNull() ?: CARD_PAUSE_MS
    }

    private fun connection(): OutsideConnection = when (sessions.status.value) {
        RemoteStatus.Connected -> if (sessions.power.value == PowerState.OFF) OutsideConnection.ASLEEP else OutsideConnection.CONNECTED
        RemoteStatus.Connecting -> OutsideConnection.CONNECTING
        else -> OutsideConnection.DISCONNECTED
    }

    private fun checkPolicy() {
        // A widget command is connecting / being sent: decide once it's done.
        if (stopping || !started || widgetJob?.isActive == true) return
        val activity = sessions.tvActivity()
        if (!cardTimer.keep(sessions.appForeground.value, activity)) {
            android.util.Log.i("HearthRemote", "notification card removed: $activity, app in foreground ${sessions.appForeground.value}")
            stop(close = false)
            return
        }
        scheduleDeadline(cardTimer.nextDeadline())
    }

    private fun scheduleDeadline(deadline: Long?) {
        if (deadline == scheduledDeadline && deadlineJob?.isActive == true) return
        deadlineJob?.cancel()
        scheduledDeadline = deadline
        deadlineJob = deadline?.let { d ->
            scope.launch {
                delay((d - SystemClock.elapsedRealtime()).coerceAtLeast(0) + 50)
                deadlineJob = null
                scheduledDeadline = null
                // Removes the card when its time is up, else shows the current state and schedules the next check.
                refresh()
            }
        }
    }

    private fun content(): OutsideContent {
        val id = sessions.deviceId
        val name = id?.let { appContainer.entry(it)?.name } ?: getString(R.string.app_name)
        val np = sessions.nowPlaying.value.takeIf { sessions.nowPlayingStatus.value == NowPlayingStatus.Connected }
        val conn = connection()
        val status = getString(
            when (conn) {
                OutsideConnection.CONNECTED -> R.string.notif_connected
                OutsideConnection.CONNECTING -> R.string.notif_connecting
                OutsideConnection.ASLEEP -> R.string.notif_asleep
                OutsideConnection.DISCONNECTED -> R.string.notif_disconnected
            }
        )
        val live = outsideContent(name, np, conn, status)
        val activity = sessions.tvActivity()
        if (activity == TvActivity.PLAYING || activity == TvActivity.PAUSED) lastLoaded = live
        return if (activity == TvActivity.IDLE && cardTimer.inGrace) graceContent(live, lastLoaded, getString(R.string.notif_loading)) else live
    }

    private fun refresh() {
        // Remove the card at once when it should go, before showing the new state.
        checkPolicy()
        if (stopping) return
        val c = content()
        // Many flows change together: only touch the session / notification when what they show changed.
        val key = listOf(c, sessions.artwork.value, sessions.deviceId, sessions.volumeControl.value,
            appContainer.store.settings.value.volumeKeys, started)
        if (key != lastShown) {
            lastShown = key
            updateSession(c)
            if (started) getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(c))
        }
    }

    private fun updateSession(c: OutsideContent) {
        val art = sessions.artwork.value
        mediaSession.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, c.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, c.text)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, c.album)
                .apply {
                    c.durationMs?.let { putLong(MediaMetadata.METADATA_KEY_DURATION, it) }
                    if (art != null) putBitmap(MediaMetadata.METADATA_KEY_ART, art)
                }
                .build()
        )
        val state = when (c.state) {
            SessionState.PLAYING -> PlaybackState.STATE_PLAYING
            SessionState.PAUSED -> PlaybackState.STATE_PAUSED
            SessionState.BUFFERING -> PlaybackState.STATE_BUFFERING
            SessionState.STOPPED -> PlaybackState.STATE_STOPPED
            SessionState.CONNECTING -> PlaybackState.STATE_CONNECTING
        }
        var actions = PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE
        if (c.hasTransport) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        // Position: the TV reports it on the wall clock; the session wants elapsedRealtime.
        val updateTime = if (c.positionTimestampMs > 0) {
            SystemClock.elapsedRealtime() - (System.currentTimeMillis() - c.positionTimestampMs).coerceAtLeast(0)
        } else SystemClock.elapsedRealtime()
        mediaSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(state, c.positionMs ?: PlaybackState.PLAYBACK_POSITION_UNKNOWN, c.rate, updateTime)
                .addCustomAction(
                    PlaybackState.CustomAction.Builder(CUSTOM_DISCONNECT, getString(R.string.notif_disconnect), R.drawable.ic_notif_disconnect).build()
                )
                .build()
        )
        // Volume keys go to the TV only while it can change its volume and the setting is on;
        // otherwise they stay with the phone.
        val remote = appContainer.store.settings.value.volumeKeys && sessions.volumeControl.value != false &&
            sessions.status.value == RemoteStatus.Connected
        if (remote != remoteVolume) {
            remoteVolume = remote
            if (remote) mediaSession.setPlaybackToRemote(volumeProvider)
            else mediaSession.setPlaybackToLocal(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
        }
    }

    private fun buildNotification(c: OutsideContent = content()): Notification {
        val id = sessions.deviceId
        val open = id?.let {
            PendingIntent.getActivity(this, REQ_OPEN, LaunchIntents.openRemote(this, it), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        mediaSession.setSessionActivity(open)
        val playing = c.state == SessionState.PLAYING || c.state == SessionState.BUFFERING
        val actions = buildList {
            if (c.hasTransport) add(action(R.drawable.ic_notif_previous, R.string.notif_previous, OutsideAction.PREVIOUS))
            add(
                action(
                    if (playing) R.drawable.ic_notif_pause else R.drawable.ic_notif_play,
                    if (playing) R.string.notif_pause else R.string.notif_play_pause,
                    OutsideAction.PLAY_PAUSE,
                )
            )
            if (c.hasTransport) add(action(R.drawable.ic_notif_next, R.string.notif_next, OutsideAction.NEXT))
            add(action(R.drawable.ic_notif_disconnect, R.string.notif_disconnect, OutsideAction.DISCONNECT))
        }
        val compact = if (c.hasTransport) intArrayOf(0, 1, 2) else intArrayOf(0, 1)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_remote)
            .setContentTitle(c.title)
            .setContentText(c.text)
            .setSubText(c.subText)
            .setLargeIcon(sessions.artwork.value)
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .apply {
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                actions.forEach { addAction(it) }
            }
            .setStyle(Notification.MediaStyle().setMediaSession(mediaSession.sessionToken).setShowActionsInCompactView(*compact))
            .build()
    }

    private fun action(icon: Int, label: Int, action: OutsideAction): Notification.Action {
        val pi = PendingIntent.getService(
            this, action.ordinal + 1,
            Intent(this, RemoteSessionService::class.java).setAction(intentActionFor(action)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Action.Builder(Icon.createWithResource(this, icon), getString(label), pi).build()
    }

    override fun onDestroy() {
        deadlineJob?.cancel()
        scope.cancel()
        mediaSession.isActive = false
        mediaSession.release()
        if (!stopping) sessions.endKeepAlive(close = false)
        super.onDestroy()
    }

    companion object {
        const val ACTION_KEEP = OUTSIDE_ACTION_PREFIX + "KEEP"
        private const val CUSTOM_DISCONNECT = "disconnect"
        const val CHANNEL_ID = "remote"
        private const val NOTIFICATION_ID = 1
        private const val REQ_OPEN = 100
        private const val POLICY_TICK_MS = 10_000L
        private const val WIDGET_CONNECT_MS = 25_000L
        private const val WIDGET_LINGER_MS = 1_500L

        /** "Remote" channel: low importance, no sound. */
        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val ch = NotificationChannel(CHANNEL_ID, context.getString(R.string.channel_remote), NotificationManager.IMPORTANCE_LOW).apply {
                description = context.getString(R.string.channel_remote_desc)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }
}
