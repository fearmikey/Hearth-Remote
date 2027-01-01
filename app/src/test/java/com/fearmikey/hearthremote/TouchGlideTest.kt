package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.core.api.TouchPhase
import com.fearmikey.hearthremote.remote.PadTouch
import com.fearmikey.hearthremote.remote.TouchGlide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TouchGlideTest {
    /** Plays finger positions (dp, one per 8 ms, as on a 120 Hz phone) and returns what the TV gets. */
    private fun play(
        path: List<Pair<Float, Float>>, units: Float = 5f, glide: TouchGlide = TouchGlide(), startMs: Long = 1000,
        tickMs: (Int) -> Long = { 16 },
    ): List<PadTouch> {
        val out = mutableListOf<PadTouch>()
        var now = startMs
        var nextTick = now
        var n = 0
        fun ticks() { while (nextTick <= now) { glide.tick(nextTick)?.let(out::add); nextTick += tickMs(n++) } }
        path.forEachIndexed { i, p ->
            if (i == 0) glide.begin(p.first, p.second, units, now)
            else glide.drag(p.first - path[i - 1].first, p.second - path[i - 1].second)
            ticks()
            now += 8
        }
        glide.release()
        while (glide.active) { assertTrue("never ends", now < startMs + 20_000); ticks(); now += 8 }
        return out
    }

    private fun line(dx: Float, dy: Float, ms: Int) = (1..ms / 8).map { dx * it / (ms / 8) to dy * it / (ms / 8) }

    /** Travel while the virtual finger touches the pad; the way back across it in the air doesn't count. */
    private fun steps(ev: List<PadTouch>) = ev.zipWithNext().filter { (_, b) -> b.phase != TouchPhase.DOWN }
        .map { (a, b) -> (b.x - a.x) to (b.y - a.y) }

    private fun assertEveryLiftIsAtRest(ev: List<PadTouch>) {
        ev.forEachIndexed { i, e ->
            if (e.phase != TouchPhase.UP) return@forEachIndexed
            val moved = ev.take(i).last { it.x != e.x || it.y != e.y }
            assertTrue("lift right after a move", e.atMs - moved.atMs >= TouchGlide.REST_MS)
        }
    }

    @Test fun sameDistanceMovesTheTvTheSameAtEverySpeed() {
        for (ms in listOf(64, 120, 240, 600, 1500)) {
            val ev = play(line(100f, 0f, ms))
            assertEquals("$ms ms", 500.0, steps(ev).sumOf { it.first }.toDouble(), 3.0)
            assertEveryLiftIsAtRest(ev)
        }
    }

    @Test fun neverFasterThanTheCapEvenWithLateTicks() {
        val ev = play(line(300f, 0f, 120)) { if (it % 7 == 3) 200L else 16L }
        for ((a, b) in ev.zipWithNext()) if (b.phase == TouchPhase.MOVE) {
            assertTrue(abs(b.x - a.x) <= TouchGlide.SPEED_DP_PER_MS * 5f * 48 + 1)
            assertTrue(abs(b.x - a.x) <= TouchGlide.SPEED_DP_PER_MS * 5f * (b.atMs - a.atMs) + 1)
        }
    }

    @Test fun longSwipeKeepsItsDirectionAcrossThePadEdge() {
        for (sign in listOf(1f, -1f)) {
            val ev = play(line(400f * sign, 0f, 1000))
            assertTrue(ev.count { it.phase == TouchPhase.DOWN } >= 2)
            assertTrue(steps(ev).all { it.first * sign >= 0 && it.second == 0 })
            assertEquals(2000.0, abs(steps(ev).sumOf { it.first }).toDouble(), 10.0)
            assertEveryLiftIsAtRest(ev)
            for ((a, b) in ev.zipWithNext()) if (b.phase == TouchPhase.DOWN) {
                assertEquals(TouchPhase.UP, a.phase)
                assertTrue(b.atMs - a.atMs >= TouchGlide.LIFT_MS)
            }
        }
    }

    @Test fun thumbArcStaysOnItsAxis() {
        // 200 dp to the right, dipping 40 dp and coming back up.
        val arc = (1..40).map { val t = it / 40f; 200f * t to 160f * t * (1 - t) }
        assertTrue(steps(play(arc)).all { it.first >= 0 && it.second == 0 })
    }

    @Test fun fingerRollingBackAtTheEndDoesNotStepBack() {
        val path = line(0f, 120f, 240) + listOf(0f to 118f, 0f to 115f, 0f to 113f)
        assertTrue(steps(play(path)).all { it.second >= 0 })
    }

    @Test fun realReversalIsFollowed() {
        val ev = play(line(100f, 0f, 400) + line(-60f, 0f, 240).map { 100f + it.first to 0f })
        val s = steps(ev).map { it.first }
        assertEquals(500.0, s.filter { it > 0 }.sum().toDouble(), 20.0)
        assertEquals(-300.0, s.filter { it < 0 }.sum().toDouble(), 5.0)
    }

    @Test fun clearTurnChangesTheAxis() {
        val ev = play(line(80f, 0f, 320) + line(0f, 80f, 320).map { 80f to it.second })
        assertEquals(400.0, steps(ev).sumOf { it.second }.toDouble(), 10.0)
    }

    @Test fun restingFingerKeepsTheTouchWithoutFloodingTheTv() {
        val g = TouchGlide()
        g.begin(20f, 0f, 5f, 0)
        val ev = (0L..3000L step 16).mapNotNull { g.tick(it) }
        assertTrue(ev.none { it.phase == TouchPhase.UP })
        assertTrue(ev.size < 15)
        g.release()
        assertEquals(TouchPhase.UP, assertNotNullEvent(g.tick(3016)).phase)
    }

    private fun assertNotNullEvent(e: PadTouch?): PadTouch { assertNotNull(e); return e!! }

    @Test fun quickSecondSwipeAddsUpAndTheTouchAlwaysEnds() {
        val g = TouchGlide()
        g.begin(60f, 0f, 5f, 0)
        val ev = mutableListOf<PadTouch>()
        g.tick(0)?.let(ev::add)
        g.release()
        g.tick(16)?.let(ev::add)
        g.begin(60f, 0f, 5f, 24)
        g.release()
        var t = 32L
        while (g.active) { g.tick(t)?.let(ev::add); t += 16; assertTrue(t < 5000) }
        assertEquals(600.0, steps(ev).sumOf { it.first }.toDouble(), 3.0)
        assertEquals(ev.count { it.phase == TouchPhase.DOWN }, ev.count { it.phase == TouchPhase.UP })
        assertFalse(g.active)
    }

    @Test fun pointsStayOnThePadAndTimesIncrease() {
        val ev = play((1..300).map { it * 13f to it * 4f }, units = 10f)
        assertTrue(ev.all { it.x in 0..1000 && it.y in 0..1000 })
        assertTrue(ev.zipWithNext().all { (a, b) -> b.atMs > a.atMs })
    }
}
