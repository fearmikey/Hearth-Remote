package com.fearmikey.hearthremote.remote

import com.fearmikey.hearthremote.core.api.TouchPhase
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** One touch event for the TV's pad; [atMs] is the event time on the SystemClock.uptimeMillis clock. */
data class PadTouch(val phase: TouchPhase, val x: Int, val y: Int, val atMs: Long = 0)

/** What the finger does on the phone's touchpad, in dp. */
sealed interface SwipeInput {
    /** Past the touch slop: travel since the finger went down, and the speed setting. */
    data class Begin(val dxDp: Float, val dyDp: Float, val unitsPerDp: Float) : SwipeInput
    /** Travel since the last input. */
    data class Drag(val dxDp: Float, val dyDp: Float) : SwipeInput
    data object Release : SwipeInput
}

/**
 * Turns finger travel into a steady touch on the TV's 1000 x 1000 pad, so the same finger distance
 * always moves the TV by about the same amount.
 *
 * The finger only adds to the distance still to go ([begin], [drag], [release]); [tick], called every
 * [TICK_MS] while [active], moves a virtual finger toward it and returns the event to send now:
 * - Speed is capped, and the virtual finger rests before every lift. tvOS answers a fast lift with
 *   momentum scrolling, which made one swipe fly and the next move a single position.
 * - One axis at a time. A thumb swipes in an arc, and the sideways part moved the focus the wrong way.
 *   The axis changes only after a clear turn ([TURN_DP]).
 * - Going back needs [REVERSE_DP] of travel, so a finger rolling back as it lifts doesn't step back.
 * - At the end of the pad the virtual finger rests, lifts, stays off the pad for [LIFT_MS] and lands
 *   on the other side. These pauses pass in real time: when the lift and the landing arrive together,
 *   the jump across the pad can read as a swipe in the opposite direction.
 *
 * Distances are in dp, times in ms. Not thread safe: call everything on one thread.
 */
class TouchGlide {
    private enum class Contact { OFF, ON, LIFTED }

    private var contact = Contact.OFF
    private var unitsPerDp = 5f
    private var fingerDown = false

    private var horizontal = true
    private var dir = 1f
    /** Travel against [dir] that hasn't counted as a change of direction yet. */
    private var backDp = 0f
    private var onAxisDp = 0f
    private var offAxisDp = 0f

    /** Pad units still to travel along [dir]; never negative. */
    private var pending = 0f
    private var x = CENTER
    private var y = CENTER
    private var lastTickMs = 0L
    private var lastMoveMs = 0L
    private var liftedMs = 0L

    /** True while [tick] still has something to send. */
    val active: Boolean get() = contact != Contact.OFF || fingerDown || pending > 0f

    /** The finger moved past the touch slop; ([dxDp], [dyDp]) is its travel since it went down. */
    fun begin(dxDp: Float, dyDp: Float, unitsPerDp: Float, nowMs: Long) {
        if (!active) lastTickMs = nowMs - TICK_MS
        this.unitsPerDp = unitsPerDp
        fingerDown = true
        val toHorizontal = abs(dxDp) >= abs(dyDp)
        val travel = if (toHorizontal) dxDp else dyDp
        // A quick second swipe the same way adds to what is left of the first one.
        if (toHorizontal != horizontal || sign(travel) != dir) pending = 0f
        steer(toHorizontal, travel)
    }

    /** The finger moved by ([dxDp], [dyDp]) since the last call. */
    fun drag(dxDp: Float, dyDp: Float) {
        if (!fingerDown) return
        val on = if (horizontal) dxDp else dyDp
        val off = if (horizontal) dyDp else dxDp
        onAxisDp += on
        offAxisDp += off
        if (abs(offAxisDp) >= TURN_DP && abs(offAxisDp) >= TURN_RATIO * abs(onAxisDp)) {
            pending = 0f
            steer(!horizontal, offAxisDp)
            return
        }
        // Progress along the axis starts a new window, so a slow drift never adds up to a turn.
        if (abs(onAxisDp) >= TURN_DP) { onAxisDp = 0f; offAxisDp = 0f }
        travel(on)
    }

    /** The finger left the pad: the remaining distance is still covered, then the TV's pad is released. */
    fun release() {
        fingerDown = false
        backDp = 0f
    }

    private fun steer(toHorizontal: Boolean, travelDp: Float) {
        horizontal = toHorizontal
        onAxisDp = 0f
        offAxisDp = 0f
        backDp = 0f
        if (travelDp != 0f) dir = sign(travelDp)
        pending = (pending + abs(travelDp) * unitsPerDp).coerceAtMost(MAX_PENDING)
    }

    private fun travel(dp: Float) {
        val forward = dp * dir
        if (forward < 0f) {
            backDp -= forward
            if (backDp < REVERSE_DP) return
            // A real change of direction: forget what was left of the old one.
            dir = -dir
            pending = backDp * unitsPerDp
            backDp = 0f
            return
        }
        val rest = forward - backDp
        backDp = (-rest).coerceAtLeast(0f)
        if (rest > 0f) pending = (pending + rest * unitsPerDp).coerceAtMost(MAX_PENDING)
    }

    /** The event to send at [nowMs], or null when there is nothing to send this time. */
    fun tick(nowMs: Long): PadTouch? {
        // A late tick must not turn into a jump.
        val dt = (nowMs - lastTickMs).coerceIn(0, MAX_TICK_MS)
        lastTickMs = nowMs
        return when (contact) {
            Contact.OFF -> if (pending > 0f) land(nowMs) else null
            Contact.LIFTED -> when {
                nowMs - liftedMs < LIFT_MS -> null
                pending > 0f -> land(nowMs)
                else -> { contact = Contact.OFF; null }
            }
            Contact.ON -> glide(dt, nowMs)
        }
    }

    private fun land(nowMs: Long): PadTouch {
        // Start on the side the swipe comes from: that leaves the most room before the next lift.
        val from = if (dir > 0) EDGE_LOW else EDGE_HIGH
        x = if (horizontal) from else CENTER
        y = if (horizontal) CENTER else from
        contact = Contact.ON
        lastMoveMs = nowMs
        return event(TouchPhase.DOWN, nowMs)
    }

    private fun glide(dt: Long, nowMs: Long): PadTouch? {
        val pos = if (horizontal) x else y
        val room = if (dir > 0) EDGE_HIGH - pos else pos - EDGE_LOW
        val step = minOf(pending, room.coerceAtLeast(0f), SPEED_DP_PER_MS * unitsPerDp * dt)
        if (step > 0f) {
            pending -= step
            if (pending < 0.5f) pending = 0f
            if (horizontal) x += step * dir else y += step * dir
            lastMoveMs = nowMs
            return event(TouchPhase.MOVE, nowMs)
        }
        val atEdge = pending > 0f && room <= 0f
        val resting = nowMs - lastMoveMs
        if ((atEdge || !fingerDown) && resting >= REST_MS) {
            contact = Contact.LIFTED
            liftedMs = nowMs
            return event(TouchPhase.UP, nowMs)
        }
        // Report the resting finger for a moment, so the TV sees it stop; then stay quiet.
        return if (resting <= REST_MS) event(TouchPhase.MOVE, nowMs) else null
    }

    private fun event(phase: TouchPhase, nowMs: Long) = PadTouch(phase, x.roundToInt(), y.roundToInt(), nowMs)

    companion object {
        /** Time between two [tick] calls: the Siri Remote's event rate. */
        const val TICK_MS = 16L
        /** Top speed of the virtual finger, in dp of finger travel per ms (scaled by the speed setting). */
        const val SPEED_DP_PER_MS = 0.6f
        const val REST_MS = 64L
        const val LIFT_MS = 80L
        const val TURN_DP = 24f
        const val TURN_RATIO = 2f
        const val REVERSE_DP = 8f
        private const val MAX_TICK_MS = 48L
        private const val CENTER = PAD_SIZE / 2f
        private const val EDGE_LOW = PAD_SIZE * 0.05f
        private const val EDGE_HIGH = PAD_SIZE * 0.95f
        /** Distance the virtual finger may lag behind: a bit more than one trip across the pad. */
        private const val MAX_PENDING = PAD_SIZE * 1.2f
    }
}
