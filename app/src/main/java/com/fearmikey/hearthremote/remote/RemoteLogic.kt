package com.fearmikey.hearthremote.remote

import android.view.KeyEvent
import com.fearmikey.hearthremote.core.api.NowPlaying
import com.fearmikey.hearthremote.core.api.PlaybackState
import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.core.api.TouchPhase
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

/** One touch event for the TV's pad. */
data class PadTouch(val phase: TouchPhase, val x: Int, val y: Int)

/**
 * Relative touchpad, like a laptop trackpad: finger travel is scaled by [unitsPerPx] (pad units per
 * screen pixel) instead of mapping the phone pad 1:1 onto the TV's 1000 x 1000 surface, which made
 * swipes too short to scrub a movie. Each touch starts at the pad center. When the virtual finger
 * reaches an edge it lifts and touches down again on the opposite side ("clutch"), so one long
 * swipe keeps scrubbing the way repeated swipes on the Siri Remote do.
 */
class PadTouchMapper(private val unitsPerPx: Float) {
    private var x = CENTER
    private var y = CENTER
    private var lastPx = 0f
    private var lastPy = 0f

    fun down(px: Float, py: Float): List<PadTouch> {
        x = CENTER; y = CENTER; lastPx = px; lastPy = py
        return listOf(PadTouch(TouchPhase.DOWN, x.roundToInt(), y.roundToInt()))
    }

    fun move(px: Float, py: Float): List<PadTouch> {
        val out = mutableListOf<PadTouch>()
        var nx = x + (px - lastPx) * unitsPerPx
        var ny = y + (py - lastPy) * unitsPerPx
        lastPx = px; lastPy = py
        val clutchX = nx < 0f || nx > PAD_SIZE
        val clutchY = ny < 0f || ny > PAD_SIZE
        if (clutchX || clutchY) {
            val ex = nx.coerceIn(0f, PAD_SIZE.toFloat())
            val ey = ny.coerceIn(0f, PAD_SIZE.toFloat())
            out += PadTouch(TouchPhase.MOVE, ex.roundToInt(), ey.roundToInt())
            out += PadTouch(TouchPhase.UP, ex.roundToInt(), ey.roundToInt())
            // Re-enter on the far side of the clutched axis (keeps going the same way), the other axis stays.
            nx = if (clutchX) (if (nx > PAD_SIZE) REENTRY_LOW else REENTRY_HIGH) else ex
            ny = if (clutchY) (if (ny > PAD_SIZE) REENTRY_LOW else REENTRY_HIGH) else ey
            out += PadTouch(TouchPhase.DOWN, nx.roundToInt(), ny.roundToInt())
        } else {
            out += PadTouch(TouchPhase.MOVE, nx.roundToInt(), ny.roundToInt())
        }
        x = nx; y = ny
        return out
    }

    fun up(): List<PadTouch> = listOf(PadTouch(TouchPhase.UP, x.roundToInt(), y.roundToInt()))

    private companion object {
        const val CENTER = PAD_SIZE / 2f
        const val REENTRY_LOW = PAD_SIZE * 0.15f
        const val REENTRY_HIGH = PAD_SIZE * 0.85f
    }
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
