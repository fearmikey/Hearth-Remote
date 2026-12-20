package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.core.api.TouchPhase
import com.fearmikey.hearthremote.remote.PadTouch
import com.fearmikey.hearthremote.remote.PadTouchMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PadTouchMapperTest {
    @Test fun startsAtCenterScalesMotionAndKeepsEventTime() {
        val m = PadTouchMapper(unitsPerPx = 2f)
        assertEquals(listOf(PadTouch(TouchPhase.DOWN, 500, 500, 1000)), m.down(100f, 900f, 1000))
        assertEquals(listOf(PadTouch(TouchPhase.MOVE, 600, 480, 1020)), m.move(150f, 890f, 1020))
        assertEquals(listOf(PadTouch(TouchPhase.UP, 600, 480, 1040)), m.up(1040))
    }

    @Test fun throttlesMovesAndFlushesTheLastPositionOnUp() {
        val m = PadTouchMapper(unitsPerPx = 1f)
        m.down(0f, 0f, 0)
        assertEquals(1, m.move(10f, 0f, 16).size)
        assertTrue(m.move(20f, 0f, 24).isEmpty()) // 8 ms later: dropped
        assertEquals(listOf(PadTouch(TouchPhase.MOVE, 530, 500, 33)), m.move(30f, 0f, 33))
        assertTrue(m.move(40f, 0f, 40).isEmpty())
        assertEquals(
            listOf(PadTouch(TouchPhase.MOVE, 540, 500, 45), PadTouch(TouchPhase.UP, 540, 500, 45)),
            m.up(45),
        )
    }

    @Test fun ignoresJitter() {
        val m = PadTouchMapper(unitsPerPx = 10f)
        m.down(0f, 0f, 0)
        assertTrue(m.move(0.4f, 0.3f, 50).isEmpty())
        assertEquals(listOf(PadTouch(TouchPhase.UP, 500, 500, 60)), m.up(60))
    }

    @Test fun clutchPausesAtTheEdgeSoTheLiftIsNotAFlick() {
        val m = PadTouchMapper(unitsPerPx = 10f)
        m.down(0f, 0f, 0)
        val ev = m.move(60f, 0f, 20) // +600 units from 500: past the right edge
        assertEquals(
            listOf(
                PadTouch(TouchPhase.MOVE, 1000, 500, 20),
                PadTouch(TouchPhase.MOVE, 1000, 500, 100), // held still for 80 ms
                PadTouch(TouchPhase.UP, 1000, 500, 100),
                PadTouch(TouchPhase.DOWN, 150, 500, 110),
            ),
            ev,
        )
        // Later events are shifted by the synthetic pause and keep going right from the re-entry point.
        assertEquals(listOf(PadTouch(TouchPhase.MOVE, 250, 500, 130)), m.move(70f, 0f, 40))
    }

    @Test fun clutchesLeftAndVertically() {
        val m = PadTouchMapper(unitsPerPx = 10f)
        m.down(100f, 100f, 0)
        assertEquals(PadTouch(TouchPhase.DOWN, 850, 500, 110), m.move(40f, 100f, 20).last())
        val m2 = PadTouchMapper(unitsPerPx = 10f)
        m2.down(0f, 0f, 0)
        assertEquals(PadTouch(TouchPhase.DOWN, 500, 150, 110), m2.move(0f, 60f, 20).last())
    }

    @Test fun timestampsNeverGoBackAndPointsStayOnThePad() {
        val m = PadTouchMapper(unitsPerPx = 25f)
        var last = Long.MIN_VALUE
        for (e in m.down(0f, 0f, 0)) last = e.atMs
        var px = 0f
        for (i in 1..300) {
            px += 13f
            for (e in m.move(px, px / 3, i * 8L)) {
                assertTrue(e.x in 0..1000 && e.y in 0..1000)
                assertTrue(e.atMs >= last); last = e.atMs
            }
        }
    }
}
