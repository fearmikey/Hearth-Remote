package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.core.api.TouchPhase
import com.fearmikey.hearthremote.remote.PadTouch
import com.fearmikey.hearthremote.remote.PadTouchMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PadTouchMapperTest {
    @Test fun startsAtCenterAndScalesMotion() {
        val m = PadTouchMapper(unitsPerPx = 2f)
        assertEquals(listOf(PadTouch(TouchPhase.DOWN, 500, 500)), m.down(100f, 900f))
        assertEquals(listOf(PadTouch(TouchPhase.MOVE, 600, 480)), m.move(150f, 890f))
        assertEquals(listOf(PadTouch(TouchPhase.UP, 600, 480)), m.up())
    }

    @Test fun clutchesAtTheEdgeAndKeepsGoing() {
        val m = PadTouchMapper(unitsPerPx = 10f)
        m.down(0f, 0f)
        val ev = m.move(60f, 0f) // +600 units from 500: past the right edge
        assertEquals(
            listOf(
                PadTouch(TouchPhase.MOVE, 1000, 500),
                PadTouch(TouchPhase.UP, 1000, 500),
                PadTouch(TouchPhase.DOWN, 150, 500),
            ),
            ev,
        )
        // Keeps moving right from the re-entry point.
        assertEquals(listOf(PadTouch(TouchPhase.MOVE, 250, 500)), m.move(70f, 0f))
    }

    @Test fun clutchesLeftAndVertically() {
        val m = PadTouchMapper(unitsPerPx = 10f)
        m.down(100f, 100f)
        val left = m.move(40f, 100f)
        assertEquals(PadTouch(TouchPhase.DOWN, 850, 500), left.last())
        val m2 = PadTouchMapper(unitsPerPx = 10f)
        m2.down(0f, 0f)
        val down = m2.move(0f, 60f)
        assertEquals(PadTouch(TouchPhase.DOWN, 500, 150), down.last())
    }

    @Test fun neverLeavesThePad() {
        val m = PadTouchMapper(unitsPerPx = 25f)
        m.down(0f, 0f)
        var px = 0f
        repeat(200) {
            px += 13f
            for (e in m.move(px, px / 3)) assertTrue(e.x in 0..1000 && e.y in 0..1000)
        }
    }
}
