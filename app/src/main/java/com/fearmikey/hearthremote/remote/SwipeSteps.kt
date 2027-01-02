package com.fearmikey.hearthremote.remote

import com.fearmikey.hearthremote.core.api.RemoteKey
import kotlin.math.abs

/** What the finger does on the phone's touchpad, in dp. */
sealed interface SwipeInput {
    /** Past the touch slop: travel since the finger went down, and the speed setting. */
    data class Begin(val dxDp: Float, val dyDp: Float, val unitsPerDp: Float) : SwipeInput
    /** Travel since the last input. */
    data class Drag(val dxDp: Float, val dyDp: Float) : SwipeInput
}

/**
 * Counts finger travel into arrow presses: one per [STEP_UNITS] of scaled travel, the first one sooner.
 *
 * Arrows on purpose: touch events on the TV's own pad passed every test against a simulated Apple TV,
 * but moved a real one at random and sometimes backward.
 */
class SwipeSteps {
    private var unitsPerDp = 5f
    private var dx = 0f
    private var dy = 0f
    private var first = true

    fun begin(dxDp: Float, dyDp: Float, unitsPerDp: Float): List<RemoteKey> {
        this.unitsPerDp = unitsPerDp
        dx = 0f
        dy = 0f
        first = true
        return drag(dxDp, dyDp)
    }

    fun drag(dxDp: Float, dyDp: Float): List<RemoteKey> {
        dx += dxDp * unitsPerDp
        dy += dyDp * unitsPerDp
        val out = mutableListOf<RemoteKey>()
        while (true) {
            val horizontal = abs(dx) >= abs(dy)
            val need = if (first) FIRST_UNITS else STEP_UNITS
            val travel = if (horizontal) dx else dy
            if (abs(travel) < need) return out
            out += if (horizontal) (if (travel > 0) RemoteKey.RIGHT else RemoteKey.LEFT)
            else (if (travel > 0) RemoteKey.DOWN else RemoteKey.UP)
            val left = if (travel > 0) travel - need else travel + need
            // The sideways part of a thumb arc never adds up to a step.
            dx = if (horizontal) left else 0f
            dy = if (horizontal) 0f else left
            first = false
        }
    }

    companion object {
        const val FIRST_UNITS = 100f
        const val STEP_UNITS = 200f
    }
}
