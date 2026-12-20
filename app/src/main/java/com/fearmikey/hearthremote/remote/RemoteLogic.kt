package com.fearmikey.hearthremote.remote

import android.view.KeyEvent
import com.fearmikey.hearthremote.core.api.NowPlaying
import com.fearmikey.hearthremote.core.api.PlaybackState
import com.fearmikey.hearthremote.core.api.RemoteKey
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Size of the virtual touchpad the Companion protocol expects. */
const val PAD_SIZE = 1000

/** Maps a point on a [width] x [height] view to the 1000 x 1000 pad, clamped to its edges. */
fun padPoint(x: Float, y: Float, width: Int, height: Int): Pair<Int, Int> {
    if (width <= 0 || height <= 0) return PAD_SIZE / 2 to PAD_SIZE / 2
    val px = (x / width * PAD_SIZE).roundToInt().coerceIn(0, PAD_SIZE)
    val py = (y / height * PAD_SIZE).roundToInt().coerceIn(0, PAD_SIZE)
    return px to py
}

/**
 * Arrow for a swipe of ([dx], [dy]) pixels, or null when it is shorter than [minDistance] (a tap).
 * The dominant axis wins; screen y grows downward.
 */
fun classifySwipe(dx: Float, dy: Float, minDistance: Float): RemoteKey? {
    if (abs(dx) < minDistance && abs(dy) < minDistance) return null
    return if (abs(dx) >= abs(dy)) {
        if (dx > 0) RemoteKey.RIGHT else RemoteKey.LEFT
    } else {
        if (dy > 0) RemoteKey.DOWN else RemoteKey.UP
    }
}

/** A touch is a tap (send SELECT) when it stayed within [slop] pixels and lasted at most [maxMs]. */
fun isTap(totalDx: Float, totalDy: Float, durationMs: Long, slop: Float, maxMs: Long = 350): Boolean =
    abs(totalDx) <= slop && abs(totalDy) <= slop && durationMs <= maxMs

/**
 * Current position in seconds: the reported position, moved forward by [NowPlaying.rate] since its
 * timestamp while playing, clamped to 0..duration. Null when the TV reports no position.
 */
fun extrapolatePosition(np: NowPlaying, nowMs: Long): Double? {
    val base = np.positionSec ?: return null
    val moving = np.state == PlaybackState.PLAYING && np.rate != 0.0 && np.positionTimestampMs > 0
    val pos = if (moving) base + np.rate * (nowMs - np.positionTimestampMs).coerceAtLeast(0) / 1000.0 else base
    val dur = np.durationSec?.takeIf { it > 0 }
    return if (dur != null) pos.coerceIn(0.0, dur) else pos.coerceAtLeast(0.0)
}

/** Fraction 0..1 for the progress bar, or null without a known duration. */
fun progressFraction(positionSec: Double?, durationSec: Double?): Float? {
    val d = durationSec?.takeIf { it > 0 } ?: return null
    val p = positionSec ?: return null
    return (p / d).coerceIn(0.0, 1.0).toFloat()
}

/** "3:05" or "1:02:03". */
fun formatTime(seconds: Double?): String {
    val s = (seconds ?: 0.0).coerceAtLeast(0.0).toLong()
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec)
    else String.format(Locale.ROOT, "%d:%02d", m, sec)
}

/** TV key for a hardware volume key, else null. */
fun volumeKeyToRemote(keyCode: Int): RemoteKey? = when (keyCode) {
    KeyEvent.KEYCODE_VOLUME_UP -> RemoteKey.VOLUME_UP
    KeyEvent.KEYCODE_VOLUME_DOWN -> RemoteKey.VOLUME_DOWN
    else -> null
}

/** Apps matching the search [query] (name or bundle id, case-insensitive), sorted by name. */
fun <T> filterApps(apps: List<T>, query: String, name: (T) -> String, id: (T) -> String): List<T> {
    val q = query.trim().lowercase()
    val hits = if (q.isEmpty()) apps else apps.filter { q in name(it).lowercase() || q in id(it).lowercase() }
    return hits.sortedBy { name(it).lowercase() }
}
