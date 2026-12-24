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

/** What the TV is doing, as far as the notification card is concerned. */
enum class TvActivity {
    /** Something plays. */
    PLAYING,
    /** Something is loaded (title) but paused or loading. */
    PAUSED,
    /**
     * Nothing loaded, stopped, or no way to know (no now-playing pairing). Also what the TV reports
     * for a moment between two items (skipping to the next episode), so the card waits a while.
     */
    IDLE,
    /** The TV reported that it went to sleep (a real asleep state, never an unknown power state). */
    ASLEEP,
    /** The remote or now playing is (re)connecting: keep what is shown for now. */
    RECONNECTING,
    /** The connection dropped (its retry is over or failed). */
    LOST,
}

/** State of the now-playing (AirPlay) link. */
enum class NowPlayingLink { UNPAIRED, CONNECTING, CONNECTED, FAILED }

/**
 * Reduces the session to a [TvActivity]. Without the "Show what's playing" pairing ([link]
 * UNPAIRED) there is no playback info, so it is always [TvActivity.IDLE]: the Companion media
 * control flags (`_iMC _mcF`) are not a reliable "something plays" signal.
 */
fun tvActivity(connection: OutsideConnection, power: PowerState, link: NowPlayingLink, np: NowPlaying?): TvActivity = when {
    connection == OutsideConnection.CONNECTING -> TvActivity.RECONNECTING
    connection == OutsideConnection.DISCONNECTED -> TvActivity.LOST
    // Only the TV's own "asleep" counts; an unknown power state (not reported yet) never does.
    connection == OutsideConnection.ASLEEP || power == PowerState.OFF -> TvActivity.ASLEEP
    link == NowPlayingLink.UNPAIRED -> TvActivity.IDLE
    link == NowPlayingLink.CONNECTING -> TvActivity.RECONNECTING
    link == NowPlayingLink.FAILED -> TvActivity.LOST
    np == null || np.state == PlaybackState.STOPPED -> TvActivity.IDLE
    np.state == PlaybackState.PLAYING -> TvActivity.PLAYING
    np.title.isNullOrBlank() -> TvActivity.IDLE
    // PAUSED, LOADING or UNKNOWN with a title.
    else -> TvActivity.PAUSED
}

/**
 * Show the notification card now that the user left the app? Never while the app is in the
 * foreground; only while something plays or is loaded (paused with a title).
 */
fun showCardOnLeave(appInForeground: Boolean, activity: TvActivity): Boolean =
    !appInForeground && (activity == TvActivity.PLAYING || activity == TvActivity.PAUSED)

/**
 * While the card is shown: whether it stays. It goes at once when the app comes to the foreground
 * or the TV sleeps; after [pauseMs] of continuous pause (playing again resets it; reconnecting
 * doesn't); and when the connection stays lost for [lostMs].
 *
 * Playback stopping or the title going away ([TvActivity.IDLE]) doesn't remove it at once: between
 * two items (skipping to the next episode) the TV briefly reports stopped / no title / loading. The
 * card stays for [graceMs] of continuous idle, or until [commandGraceMs] after the last transport
 * command from outside the app ([onCommand]: Next / Previous / Play-Pause), whichever is later;
 * anything playing or loaded again within that carries on as normal.
 *
 * Once [keep] returns false the card is gone for good (the service stops; a foreground service
 * can't watch without a notification). [now] is injected for tests; call [keep] on every change
 * and again at [nextDeadline].
 */
class CardTimer(
    private val now: () -> Long,
    private val pauseMs: Long = CARD_PAUSE_MS,
    private val lostMs: Long = 5_000,
    private val graceMs: Long = CARD_IDLE_GRACE_MS,
    private val commandGraceMs: Long = CARD_COMMAND_GRACE_MS,
) {
    private var pausedSince: Long? = null
    private var lostSince: Long? = null
    private var idleSince: Long? = null
    private var commandAt: Long? = null

    /** True while the TV is idle but the card is kept for the grace period (show it as loading). */
    val inGrace: Boolean get() = idleSince != null

    /** A transport command (Next / Previous / Play-Pause) was sent from outside the app. */
    fun onCommand() {
        commandAt = now()
    }

    fun keep(appInForeground: Boolean, activity: TvActivity): Boolean {
        if (appInForeground) return false
        val t = now()
        lostSince = if (activity == TvActivity.LOST) lostSince ?: t else null
        when (activity) {
            TvActivity.ASLEEP -> return false
            TvActivity.IDLE -> {
                // A pause that ends in idle (Next pressed while paused) is not a pause any more.
                pausedSince = null
                idleSince = idleSince ?: t
            }
            TvActivity.PLAYING -> {
                pausedSince = null
                idleSince = null
            }
            TvActivity.PAUSED -> {
                pausedSince = pausedSince ?: t
                idleSince = null
            }
            TvActivity.RECONNECTING, TvActivity.LOST -> Unit
        }
        return nextDeadline()?.let { t < it } ?: true
    }

    /** The earliest time at which [keep] turns false if nothing changes, or null. */
    fun nextDeadline(): Long? = listOfNotNull(
        idleSince?.let { since -> maxOf(since + graceMs, commandAt?.let { it + commandGraceMs } ?: 0L) },
        pausedSince?.let { it + pauseMs },
        lostSince?.let { it + lostMs },
    ).minOrNull()
}

/** How long a paused card stays. */
const val CARD_PAUSE_MS = 10 * 60_000L

/** How long the card waits when playback stops or the title goes away (e.g. between two episodes). */
const val CARD_IDLE_GRACE_MS = 15_000L

/** After Next / Previous / Play-Pause from outside the app, the card waits at least this long from the command. */
const val CARD_COMMAND_GRACE_MS = 30_000L

/** True for the buttons that make the TV switch or start/stop an item ([CardTimer.onCommand]). */
fun isTransport(action: OutsideAction): Boolean =
    action == OutsideAction.NEXT || action == OutsideAction.PREVIOUS || action == OutsideAction.PLAY_PAUSE

/**
 * What the card shows during the grace period ([CardTimer.inGrace]): the last item that played or
 * was loaded ([last]), with [loadingText] as its text, or, with none, the TV name (from [live]) and
 * [loadingText]. Shown as buffering with the transport buttons kept, so Next / Previous still work.
 */
fun graceContent(live: OutsideContent, last: OutsideContent?, loadingText: String): OutsideContent {
    val base = last?.takeIf { it.subText != null } ?: live
    return base.copy(
        text = loadingText,
        durationMs = null,
        positionMs = null,
        positionTimestampMs = 0,
        rate = 0f,
        state = SessionState.BUFFERING,
        hasTransport = true,
    )
}
