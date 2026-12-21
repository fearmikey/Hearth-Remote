package com.fearmikey.hearthremote.outside

import com.fearmikey.hearthremote.core.api.MediaCommand
import com.fearmikey.hearthremote.core.api.NowPlaying
import com.fearmikey.hearthremote.core.api.PlaybackState
import com.fearmikey.hearthremote.core.api.PowerState
import com.fearmikey.hearthremote.core.api.RemoteKey

// Pure logic behind the notification / lock-screen remote (unit tested on the JVM).

/** A button outside the app: notification, lock-screen media player, volume keys, widget. */
enum class OutsideAction { PREVIOUS, PLAY_PAUSE, NEXT, VOLUME_UP, VOLUME_DOWN, DISCONNECT }

const val OUTSIDE_ACTION_PREFIX = "com.fearmikey.hearthremote.action."

/** Intent action of a notification / widget button. */
fun intentActionFor(action: OutsideAction): String = OUTSIDE_ACTION_PREFIX + action.name

/** The [OutsideAction] an intent action stands for, or null (e.g. the service's KEEP action). */
fun outsideActionFor(intentAction: String?): OutsideAction? =
    intentAction?.removePrefix(OUTSIDE_ACTION_PREFIX)?.takeIf { it != intentAction }
        ?.let { name -> OutsideAction.entries.firstOrNull { it.name == name } }

/** What an [OutsideAction] sends to the TV. */
sealed interface TvCommand {
    data class Media(val command: MediaCommand) : TvCommand
    data class Key(val key: RemoteKey) : TvCommand
    /** Close the session and stop the service (not sent to the TV). */
    data object Disconnect : TvCommand
}

/**
 * [state]: the now-playing state when the AirPlay source is connected, else null. Play/pause is an
 * explicit command when the state is known (like the now-playing card), else the Play/Pause key.
 */
fun commandFor(action: OutsideAction, state: PlaybackState?): TvCommand = when (action) {
    OutsideAction.PREVIOUS -> TvCommand.Media(MediaCommand.PREVIOUS)
    OutsideAction.NEXT -> TvCommand.Media(MediaCommand.NEXT)
    OutsideAction.PLAY_PAUSE -> when (state) {
        PlaybackState.PLAYING -> TvCommand.Media(MediaCommand.PAUSE)
        PlaybackState.PAUSED -> TvCommand.Media(MediaCommand.PLAY)
        else -> TvCommand.Key(RemoteKey.PLAY_PAUSE)
    }
    OutsideAction.VOLUME_UP -> TvCommand.Key(RemoteKey.VOLUME_UP)
    OutsideAction.VOLUME_DOWN -> TvCommand.Key(RemoteKey.VOLUME_DOWN)
    OutsideAction.DISCONNECT -> TvCommand.Disconnect
}

/** VolumeProvider.onAdjustVolume direction (+1 / -1 / 0) to a TV key; 0 (or anything else) sends nothing. */
fun volumeDirectionToAction(direction: Int): OutsideAction? = when {
    direction > 0 -> OutsideAction.VOLUME_UP
    direction < 0 -> OutsideAction.VOLUME_DOWN
    else -> null
}

/** Playback state shown on the lock-screen player (mapped to android.media.session.PlaybackState). */
enum class SessionState { PLAYING, PAUSED, BUFFERING, STOPPED, CONNECTING }

/** Text and media metadata for the notification and the MediaSession. */
data class OutsideContent(
    /** Notification title / METADATA_KEY_TITLE. */
    val title: String,
    /** Notification text / METADATA_KEY_ARTIST: the artist (or app) or the connection status. */
    val text: String?,
    /** Notification sub text: the TV name when the title is the song. */
    val subText: String?,
    val album: String?,
    val durationMs: Long?,
    /** Position at [positionTimestampMs] (wall clock) with [rate], for the lock-screen scrubber. */
    val positionMs: Long?,
    val positionTimestampMs: Long,
    val rate: Float,
    val state: SessionState,
    /** Show Previous/Next (only with now playing: without it the TV may not know a queue). */
    val hasTransport: Boolean,
)

/** Connection as the notification shows it. */
enum class OutsideConnection { CONNECTING, CONNECTED, ASLEEP, DISCONNECTED }

/**
 * [np]: now playing when the AirPlay source is paired and connected, else null. With a title the
 * notification shows title / artist with the TV name as sub text; otherwise the TV name and
 * [statusText] (e.g. "Connected").
 */
fun outsideContent(tvName: String, np: NowPlaying?, connection: OutsideConnection, statusText: String): OutsideContent {
    val title = np?.title?.takeIf { it.isNotBlank() }
    val state = when {
        connection == OutsideConnection.CONNECTING -> SessionState.CONNECTING
        connection == OutsideConnection.DISCONNECTED -> SessionState.STOPPED
        np == null -> SessionState.PAUSED
        else -> when (np.state) {
            PlaybackState.PLAYING -> SessionState.PLAYING
            PlaybackState.LOADING -> SessionState.BUFFERING
            PlaybackState.STOPPED -> SessionState.STOPPED
            PlaybackState.PAUSED, PlaybackState.UNKNOWN -> SessionState.PAUSED
        }
    }
    return if (title != null) {
        OutsideContent(
            title = title,
            text = np.artist?.takeIf { it.isNotBlank() } ?: np.appName?.takeIf { it.isNotBlank() },
            subText = tvName,
            album = np.album?.takeIf { it.isNotBlank() },
            durationMs = np.durationSec?.takeIf { it > 0 }?.let { (it * 1000).toLong() },
            positionMs = np.positionSec?.let { (it.coerceAtLeast(0.0) * 1000).toLong() },
            positionTimestampMs = np.positionTimestampMs,
            rate = if (state == SessionState.PLAYING) np.rate.toFloat() else 0f,
            state = state,
            hasTransport = true,
        )
    } else {
        OutsideContent(
            title = tvName, text = statusText, subText = null, album = null, durationMs = null,
            positionMs = null, positionTimestampMs = 0, rate = 0f, state = state, hasTransport = np != null,
        )
    }
}

/** Why the service stopped by itself. */
enum class StopReason { CONNECTION_LOST, ASLEEP, IDLE }

/** One look at the session for [AutoStopPolicy]. */
data class SessionSnapshot(
    val connection: OutsideConnection,
    val power: PowerState,
    /** Something is playing (known only with now playing; without it, never). */
    val playing: Boolean,
)

/**
 * When the notification service stops by itself: the connection is gone and its automatic
 * reconnect failed (disconnected for [lostMs]), the TV has been asleep for [asleepMs], or nothing
 * has played for [idleMs]. [now] is injected for tests; call [check] on every change and on a timer.
 */
class AutoStopPolicy(
    private val now: () -> Long,
    private val lostMs: Long = 5_000,
    private val asleepMs: Long = 2 * 60_000,
    private val idleMs: Long = 15 * 60_000,
) {
    private var lostSince: Long? = null
    private var asleepSince: Long? = null
    private var idleSince: Long = now()

    fun check(s: SessionSnapshot): StopReason? {
        val t = now()
        lostSince = if (s.connection == OutsideConnection.DISCONNECTED) lostSince ?: t else null
        asleepSince = if (s.connection != OutsideConnection.DISCONNECTED && s.power == PowerState.OFF) asleepSince ?: t else null
        if (s.playing) idleSince = t
        return when {
            lostSince?.let { t - it >= lostMs } == true -> StopReason.CONNECTION_LOST
            asleepSince?.let { t - it >= asleepMs } == true -> StopReason.ASLEEP
            t - idleSince >= idleMs -> StopReason.IDLE
            else -> null
        }
    }
}
