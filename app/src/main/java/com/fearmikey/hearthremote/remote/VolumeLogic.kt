package com.fearmikey.hearthremote.remote

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Rate limit for the volume slider: while the finger drags, at most one level every [intervalMs]
 * goes to the TV (a 120 Hz drag would otherwise send a request per frame), changes smaller than
 * [minStep] are skipped, and the release always sends the final level unless it already went out.
 */
class VolumeSendThrottle(private val intervalMs: Long = 150, private val minStep: Float = 0.01f) {
    private var lastSentAtMs: Long? = null
    private var lastSent: Float? = null

    /** A drag moved to [level] at [nowMs]: the level to send now, or null to wait. */
    fun onDrag(level: Float, nowMs: Long): Float? {
        val at = lastSentAtMs
        if (at != null && nowMs - at < intervalMs) return null
        if (lastSent?.let { abs(it - level) < minStep } == true) return null
        return mark(level, nowMs)
    }

    /** The finger lifted at [level]: the final level to send, or null when the TV already has it. */
    fun onRelease(level: Float, nowMs: Long): Float? {
        val sent = lastSent
        val result = if (sent != null && abs(sent - level) < VOLUME_EPSILON) null else mark(level, nowMs)
        lastSentAtMs = null
        lastSent = null
        return result
    }

    private fun mark(level: Float, nowMs: Long): Float {
        lastSentAtMs = nowMs
        lastSent = level
        return level
    }
}

/** Below this the TV's reported level counts as the one the user picked (the TV may round). */
const val VOLUME_EPSILON = 0.005f

/** Within [tolerance] of [target]: the TV has settled on the slider's level, drop the optimistic value. */
fun volumeSettled(reported: Float, target: Float, tolerance: Float = 0.02f): Boolean = abs(reported - target) <= tolerance

/**
 * What the slider shows: nothing when the TV doesn't report a level (the layout stays as before),
 * otherwise the optimistic level while dragging or settling, else the TV's.
 */
fun shownVolume(reported: Float?, optimistic: Float?): Float? = if (reported == null) null else optimistic ?: reported

/** 0..1 as a whole percentage, clamped. */
fun volumePercent(level: Float): Int = (level.coerceIn(0f, 1f) * 100).roundToInt()
