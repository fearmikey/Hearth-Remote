package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.remote.VolumeStepper
import com.fearmikey.hearthremote.remote.VolumeStepper.Action
import com.fearmikey.hearthremote.remote.VolumeStepper.Stop
import com.fearmikey.hearthremote.remote.shownVolume
import com.fearmikey.hearthremote.remote.volumeLabel
import com.fearmikey.hearthremote.remote.volumePercent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class VolumeLogicTest {
    /**
     * A TV behind the Apple TV: each Volume Up/Down press moves it by [step] (clamped to 0..[max]);
     * the Apple TV reports the new level [latencyMs] later, rounded to whole percent like CEC does.
     * [follows] = false: presses are acknowledged but nothing changes.
     */
    private class FakeTv(
        start: Float,
        val step: Float,
        val latencyMs: Long = 150,
        val follows: Boolean = true,
        val max: Float = 1f,
    ) {
        var actual = start
        var reported = start
        val pending = ArrayDeque<Pair<Long, Float>>()
        var presses = 0
        val pressTimes = mutableListOf<Long>()

        fun press(up: Boolean, now: Long) {
            presses++
            pressTimes += now
            if (follows) actual = (actual + if (up) step else -step).coerceIn(0f, max)
            pending.addLast(now + latencyMs to (actual * 100).roundToInt() / 100f)
        }
    }

    /** Drives [s] against [tv] on a fake clock; [targets] are (time, slider level) moves. Returns the end time. */
    private fun run(s: VolumeStepper, tv: FakeTv, vararg targets: Pair<Long, Float>, startMs: Long = 0, pressMs: Long = 0): Long {
        val script = ArrayDeque(targets.sortedBy { it.first })
        var now = startMs
        s.onLevel(tv.reported, now)
        repeat(100_000) {
            while (tv.pending.isNotEmpty() && tv.pending.first().first <= now) {
                tv.reported = tv.pending.removeFirst().second
                s.onLevel(tv.reported, now)
            }
            while (script.isNotEmpty() && script.first().first <= now) s.retarget(script.removeFirst().second)
            val wake = listOfNotNull(tv.pending.firstOrNull()?.first, script.firstOrNull()?.first).minOrNull()
            when (val a = s.next(now)) {
                is Action.Press -> {
                    // The caller waits for the press's round trip before it asks again.
                    tv.press(a.up, now)
                    now += pressMs
                    s.pressDone(now)
                }
                is Action.Wait -> {
                    assertTrue("wait must move time forward", a.untilMs > now)
                    now = minOf(a.untilMs, wake ?: Long.MAX_VALUE)
                }
                Action.Done -> now = wake ?: return now
            }
        }
        error("did not finish")
    }

    private fun near(expected: Float, actual: Float, tol: Float) =
        assertTrue("expected $expected ± $tol, was $actual", abs(expected - actual) <= tol)

    @Test
    fun cecTvWithOnePercentStepsReachesTheTarget() {
        // Michael's case: TV at 48 %, drag to 80 %, the TV steps 1 % per press.
        val tv = FakeTv(start = 0.48f, step = 0.01f)
        val s = VolumeStepper()
        s.newGesture()
        val end = run(s, tv, 0L to 0.80f)
        near(0.80f, tv.reported, 0.005f)
        assertEquals(Stop.REACHED, s.stopReason)
        assertEquals(32, tv.presses)
        near(0.01f, s.step, 0.001f)
        assertTrue("took $end ms", end < 8_000)
        // Never faster than one press per 130 ms.
        assertTrue(tv.pressTimes.zipWithNext().all { (a, b) -> b - a >= 130 })
    }

    @Test
    fun coarseStepsStopWithinHalfAStep() {
        // pyatv's fake: 5 % per press. 10 % -> 62 % lands on 60 % (the nearest step).
        val tv = FakeTv(start = 0.10f, step = 0.05f)
        val s = VolumeStepper()
        s.newGesture()
        run(s, tv, 0L to 0.62f)
        near(0.60f, tv.reported, 0.001f)
        assertEquals(10, tv.presses)
        assertEquals(Stop.REACHED, s.stopReason)
    }

    @Test
    fun goingDown() {
        val tv = FakeTv(start = 0.70f, step = 0.01f)
        val s = VolumeStepper()
        s.newGesture()
        run(s, tv, 0L to 0.55f)
        near(0.55f, tv.reported, 0.005f)
        assertEquals(15, tv.presses)
    }

    @Test
    fun tvThatIgnoresPressesStopsAfterTwo() {
        val tv = FakeTv(start = 0.48f, step = 0.01f, follows = false)
        val s = VolumeStepper()
        s.newGesture()
        run(s, tv, 0L to 0.90f)
        assertEquals(Stop.STUCK, s.stopReason)
        assertEquals(2, tv.presses)
        assertFalse(s.active)
    }

    @Test
    fun tvAtItsLimitStopsAfterOneUselessBurst() {
        // The TV tops out at 60 %: the burst that moves nothing ends the gesture.
        val tv = FakeTv(start = 0.50f, step = 0.01f, max = 0.60f)
        val s = VolumeStepper()
        s.newGesture()
        run(s, tv, 0L to 0.90f)
        near(0.60f, tv.reported, 0.001f)
        assertEquals(Stop.STUCK, s.stopReason)
        assertTrue("presses ${tv.presses}", tv.presses <= 10 + 10 + 1)
    }

    @Test
    fun aHaltedGestureIgnoresFurtherMovesUntilTheNextFingerDown() {
        // TV stuck at its 60 % limit while the finger keeps dragging up: no new bursts per move.
        val tv = FakeTv(start = 0.50f, step = 0.01f, max = 0.60f)
        val s = VolumeStepper()
        s.newGesture()
        run(s, tv, 0L to 0.90f, 10_000L to 0.95f, 11_000L to 0.97f)
        assertEquals(Stop.STUCK, s.stopReason)
        val pressed = tv.presses
        s.retarget(0.99f)
        assertEquals(Action.Done, s.next(20_000))
        assertEquals(pressed, tv.presses)
        // A new finger-down tries again (and gives up again after one burst).
        s.newGesture()
        s.retarget(0.40f)
        assertEquals(Action.Press(false), s.next(20_000))
    }

    @Test
    fun pressesPerGestureAreCapped() {
        val tv = FakeTv(start = 0f, step = 0.01f)
        val s = VolumeStepper(maxPresses = 30)
        s.newGesture()
        run(s, tv, 0L to 1f)
        assertEquals(30, tv.presses)
        assertEquals(Stop.CAP, s.stopReason)
        near(0.30f, tv.reported, 0.001f)
        // A new gesture gets a fresh budget.
        s.newGesture()
        run(s, tv, 100_000L to 0.5f, startMs = 100_000)
        near(0.50f, tv.reported, 0.005f)
        assertEquals(50, tv.presses)
    }

    @Test
    fun tinyDragSendsNothing() {
        val tv = FakeTv(start = 0.48f, step = 0.01f)
        val s = VolumeStepper()
        s.newGesture()
        run(s, tv, 0L to 0.485f)
        assertEquals(0, tv.presses)
        assertEquals(Stop.REACHED, s.stopReason)
    }

    @Test
    fun firstPressProbesThenBurstsUseTheLearnedStep() {
        val tv = FakeTv(start = 0.20f, step = 0.04f)
        val s = VolumeStepper()
        assertFalse(s.learned)
        s.newGesture()
        s.onLevel(tv.reported, 0)
        s.retarget(0.60f)
        assertEquals(Action.Press(true), s.next(0))
        // Waits for the level to move before pressing again.
        assertTrue(s.next(10) is Action.Wait)
        tv.press(true, 0)
        s.onLevel(0.24f, 150)
        assertEquals(Action.Press(true), s.next(150))
        assertTrue(s.learned)
        near(0.04f, s.step, 0.0001f)
        // The learned step survives into the next gesture: no probe, a burst right away.
        val tv2 = FakeTv(start = 0.24f, step = 0.04f)
        val s2 = VolumeStepper(initialStep = s.step)
        s2.newGesture()
        run(s2, tv2, 0L to 0.60f)
        near(0.60f, tv2.reported, 0.02f)
        assertEquals(9, tv2.presses)
    }

    @Test
    fun learnedStepKeepsLaterGesturesFast() {
        val tv = FakeTv(start = 0.30f, step = 0.01f)
        val s = VolumeStepper()
        s.newGesture()
        val first = run(s, tv, 0L to 0.40f)
        s.newGesture()
        val second = run(s, tv, 50_000L to 0.50f, startMs = 50_000) - 50_000
        near(0.50f, tv.reported, 0.005f)
        // The second gesture skips the probe round trip.
        assertTrue("first $first ms, second $second ms", second < first)
    }

    @Test
    fun retargetWhileDraggingFollowsTheFinger() {
        // Drag up to 80 %, then back down to 35 % while the presses are going out.
        val tv = FakeTv(start = 0.20f, step = 0.01f)
        val s = VolumeStepper()
        s.newGesture()
        run(s, tv, 0L to 0.80f, 1_200L to 0.35f)
        near(0.35f, tv.reported, 0.005f)
        assertEquals(Stop.REACHED, s.stopReason)
    }

    @Test
    fun slowReportsDoNotOvershoot() {
        // The Apple TV reports late (600 ms): bursts wait for the level instead of piling on presses.
        val tv = FakeTv(start = 0.10f, step = 0.01f, latencyMs = 600)
        val s = VolumeStepper()
        s.newGesture()
        run(s, tv, 0L to 0.40f)
        near(0.40f, tv.reported, 0.01f)
        assertTrue("presses ${tv.presses}", tv.presses <= 32)
    }

    @Test
    fun slowPressRoundTripsDoNotOvershoot() {
        // Seen on the emulator: each press takes ~300 ms to be acknowledged and the level follows
        // ~350 ms after that. The quiet window counts from the acknowledgment, so no step is
        // mis-learned and no correction press is needed.
        val tv = FakeTv(start = 0.80f, step = 0.02f, latencyMs = 650)
        val s = VolumeStepper()
        s.newGesture()
        run(s, tv, 0L to 0.20f, pressMs = 300)
        near(0.20f, tv.reported, 0.001f)
        assertEquals(30, tv.presses)
        near(0.02f, s.step, 0.0005f)
    }

    @Test
    fun dragThatStartsAboveTheLevelAndSweepsDownStillGetsThere() {
        // Seen with pyatv's fake: the finger lands just above the TV's level (one Up press), then
        // sweeps down to 25 % while that press is still in flight.
        val tv = FakeTv(start = 0.10f, step = 0.05f, latencyMs = 150)
        val s = VolumeStepper()
        s.newGesture()
        val t0 = run(s, tv, 0L to 0.55f, pressMs = 300) + 5_000
        near(0.55f, tv.reported, 0.001f)
        s.newGesture()
        val sweep = (0..10).map { i -> (t0 + i * 240L) to (0.62f - i * 0.037f) }.toTypedArray()
        run(s, tv, *sweep, startMs = t0, pressMs = 300)
        assertEquals(Stop.REACHED, s.stopReason)
        near(0.25f, tv.reported, 0.026f)
    }

    @Test
    fun reportsSlowerThanTheQuietWindowAreNotMistakenForALimit() {
        // Seen with pyatv's fake on a busy emulator: the level arrived after the 400 ms quiet
        // window, and the gesture stopped as STUCK. Without any movement it now waits 1.5 s.
        val tv = FakeTv(start = 0.55f, step = 0.05f, latencyMs = 900)
        val s = VolumeStepper(initialStep = 0.05f)
        s.newGesture()
        run(s, tv, 0L to 0.25f, pressMs = 50)
        assertEquals(Stop.REACHED, s.stopReason)
        near(0.25f, tv.reported, 0.001f)
        assertEquals(6, tv.presses)
    }

    @Test
    fun wrongGuessCorrectsOnceThenAccepts() {
        // Step 6.25 %: a 3 % drag can't land closer than where it started; at most one correction.
        val tv = FakeTv(start = 0.50f, step = 0.0625f)
        val s = VolumeStepper()
        s.newGesture()
        run(s, tv, 0L to 0.53f)
        assertTrue("presses ${tv.presses}", tv.presses <= 2)
        assertFalse(s.active)
    }

    @Test
    fun levelGoneStopsAndCancelStops() {
        val s = VolumeStepper()
        s.newGesture()
        s.onLevel(0.3f, 0)
        s.retarget(0.6f)
        assertEquals(Action.Press(true), s.next(0))
        s.onLevel(null, 50)
        assertEquals(Action.Done, s.next(60))
        assertEquals(Stop.NO_LEVEL, s.stopReason)

        val c = VolumeStepper()
        c.newGesture()
        c.onLevel(0.3f, 0)
        c.retarget(0.6f)
        assertEquals(Action.Press(true), c.next(0))
        c.cancel()
        assertEquals(Action.Done, c.next(10))
        assertEquals(Stop.CANCELLED, c.stopReason)
    }

    @Test
    fun noLevelNoPresses() {
        val s = VolumeStepper()
        s.newGesture()
        s.retarget(0.6f)
        assertEquals(Action.Done, s.next(0))
        assertEquals(Stop.NO_LEVEL, s.stopReason)
    }

    @Test
    fun sliderAndLabel() {
        assertNull(shownVolume(reported = null, optimistic = 0.5f)) // TV doesn't report: no slider
        assertEquals(0.3f, shownVolume(reported = 0.3f, optimistic = null))
        assertEquals(0.5f, shownVolume(reported = 0.3f, optimistic = 0.5f))
        // Label: the finger while dragging, the TV's real level otherwise (also while presses go out).
        assertEquals(0.5f, volumeLabel(reported = 0.3f, optimistic = 0.5f, dragging = true))
        assertEquals(0.3f, volumeLabel(reported = 0.3f, optimistic = 0.5f, dragging = false))
        assertEquals(0.3f, volumeLabel(reported = 0.3f, optimistic = null, dragging = false))
        assertNull(volumeLabel(reported = null, optimistic = 0.5f, dragging = true))
    }

    @Test
    fun percent() {
        assertEquals(0, volumePercent(0f))
        assertEquals(37, volumePercent(0.37f))
        assertEquals(100, volumePercent(1f))
        assertEquals(100, volumePercent(1.4f))
        assertEquals(0, volumePercent(-1f))
    }
}
