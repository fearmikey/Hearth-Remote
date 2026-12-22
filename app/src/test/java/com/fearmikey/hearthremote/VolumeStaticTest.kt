package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.core.api.VolumeCapabilities
import com.fearmikey.hearthremote.data.DeviceCodec
import com.fearmikey.hearthremote.data.decodeVolumeMark
import com.fearmikey.hearthremote.data.encodeVolumeMark
import com.fearmikey.hearthremote.data.volumeMarkKey
import com.fearmikey.hearthremote.remote.VolumeMark
import com.fearmikey.hearthremote.remote.VolumeStaticDetector
import com.fearmikey.hearthremote.remote.VolumeStaticDetector.Change
import com.fearmikey.hearthremote.remote.VolumeStepper
import com.fearmikey.hearthremote.remote.VolumeStepper.Action
import com.fearmikey.hearthremote.remote.volumeMarkAfter
import com.fearmikey.hearthremote.remote.volumeSliderAllowed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeStaticTest {
    @Test
    fun cecTvReportingAFixedLevelIsMarkedAfterTwoPresses() {
        // The real-device case: Apple TV over HDMI-CEC keeps reporting 48 % while the TV moves.
        val d = VolumeStaticDetector()
        d.onLevel(0.48f)
        d.onPress(up = false, nowMs = 1_000)
        assertNull(d.checkAt()) // one press proves nothing
        d.onPress(up = false, nowMs = 1_400)
        assertEquals(2_900L, d.checkAt())
        assertNull(d.check(2_899))
        assertFalse(d.static)
        assertEquals(Change.MARK, d.check(2_900))
        assertTrue(d.static)
        assertNull(d.checkAt())
        assertNull(d.check(10_000)) // marked once
    }

    @Test
    fun levelThatFollowsThePressesIsNotMarked() {
        val d = VolumeStaticDetector()
        assertNull(d.onLevel(0.48f)) // baseline
        d.onPress(up = false, nowMs = 0)
        assertEquals(Change.MOVED, d.onLevel(0.46f))
        d.onPress(up = false, nowMs = 300)
        d.onPress(up = false, nowMs = 600)
        assertEquals(Change.MOVED, d.onLevel(0.44f))
        assertNull(d.checkAt())
        assertNull(d.check(5_000))
        assertFalse(d.static)
    }

    @Test
    fun lateButInTimeReportResetsTheRun() {
        val d = VolumeStaticDetector()
        d.onLevel(0.5f)
        d.onPress(up = true, nowMs = 0)
        d.onPress(up = true, nowMs = 200)
        d.onLevel(0.52f) // arrives 1.2 s after the last press: still in time
        assertNull(d.check(1_700))
        assertFalse(d.static)
    }

    @Test
    fun keepPressingExtendsTheWindow() {
        val d = VolumeStaticDetector()
        d.onLevel(0.5f)
        d.onPress(up = true, nowMs = 0)
        d.onPress(up = true, nowMs = 1_000)
        d.onPress(up = true, nowMs = 2_000)
        assertNull(d.check(2_499)) // 1.5 s after the 2nd press, but a 3rd press came
        assertEquals(Change.MARK, d.check(3_500))
    }

    @Test
    fun directionChangeStartsANewRun() {
        val d = VolumeStaticDetector()
        d.onLevel(0.5f)
        d.onPress(up = true, nowMs = 0)
        d.onPress(up = false, nowMs = 200)
        assertNull(d.checkAt())
        d.onPress(up = false, nowMs = 400)
        assertEquals(Change.MARK, d.check(1_900))
    }

    @Test
    fun pressingTowardALimitTheTvIsAtIsNotStatic() {
        val down = VolumeStaticDetector()
        down.onLevel(0f)
        down.onPress(up = false, nowMs = 0)
        down.onPress(up = false, nowMs = 200)
        assertNull(down.check(5_000))
        assertFalse(down.static)

        val up = VolumeStaticDetector()
        up.onLevel(1f)
        up.onPress(up = true, nowMs = 0)
        up.onPress(up = true, nowMs = 200)
        assertNull(up.check(5_000))
        assertFalse(up.static)

        // At 0 % pressing + is the other direction: a TV that doesn't move then is static.
        val away = VolumeStaticDetector()
        away.onLevel(0f)
        away.onPress(up = true, nowMs = 0)
        away.onPress(up = true, nowMs = 200)
        assertEquals(Change.MARK, away.check(1_700))
    }

    @Test
    fun noLevelNoDetection() {
        val d = VolumeStaticDetector()
        d.onPress(up = true, nowMs = 0)
        d.onPress(up = true, nowMs = 200)
        assertNull(d.checkAt())
        assertNull(d.check(5_000))
        d.onLevel(0.5f)
        d.onPress(up = true, nowMs = 6_000)
        d.onPress(up = true, nowMs = 6_200)
        d.onLevel(null) // the level went away
        assertNull(d.check(9_000))
        assertFalse(d.static)
    }

    @Test
    fun storedMarkStaysUntilTheLevelIsSeenMoving() {
        // Next connect: the stored mark comes back; the first report is only a baseline.
        val d = VolumeStaticDetector(initiallyStatic = true)
        assertNull(d.onLevel(0.48f))
        assertTrue(d.static)
        assertNull(d.onLevel(0.48f)) // same level again: still static
        d.onPress(up = true, nowMs = 0) // presses while static change nothing
        assertNull(d.checkAt())
        assertEquals(Change.MOVED, d.onLevel(0.30f)) // e.g. switched to an AirPlay speaker
        assertFalse(d.static)
        assertEquals(Change.MOVED, d.onLevel(0.32f)) // every move is reported; the caller keeps LIVE
    }

    @Test
    fun newSessionTreatsTheNextReportAsBaseline() {
        val d = VolumeStaticDetector(initiallyStatic = true)
        d.onLevel(0.48f)
        d.newSession() // another TV / reconnect: its first level differs, but that's not a change
        assertNull(d.onLevel(0.20f))
        assertTrue(d.static)
        // Going away and coming back (null in between) is also a baseline.
        assertNull(d.onLevel(null))
        assertNull(d.onLevel(0.70f))
        assertTrue(d.static)
    }

    @Test
    fun markAfterClearNeedsNewPresses() {
        val d = VolumeStaticDetector(initiallyStatic = true)
        d.onLevel(0.48f)
        assertEquals(Change.MOVED, d.onLevel(0.40f))
        d.onPress(up = false, nowMs = 0)
        d.onPress(up = false, nowMs = 150)
        assertEquals(Change.MARK, d.check(1_650))
    }

    @Test
    fun stepperOnAStaticLevelStopsAndDetectorMarksAtTheSameTime() {
        // Replays the real log: slider drag 48 -> 10, two presses, STUCK; the level never moves.
        val s = VolumeStepper()
        val d = VolumeStaticDetector()
        s.onLevel(0.48f, 0)
        d.onLevel(0.48f)
        s.newGesture()
        s.retarget(0.10f)
        var now = 0L
        var marked: Long? = null
        repeat(200) {
            when (val a = s.next(now)) {
                is Action.Press -> {
                    s.pressDone(now + 40)
                    d.onPress(a.up, now + 40)
                }
                is Action.Wait -> now = a.untilMs
                Action.Done -> now += 100
            }
            if (marked == null && d.check(now) == Change.MARK) marked = now
        }
        assertEquals(VolumeStepper.Stop.STUCK, s.stopReason)
        assertEquals(2, s.presses)
        assertTrue(d.static)
        assertTrue(marked!! <= 3_200)
    }

    @Test
    fun storeKeyIsPerDeviceAndNotADeviceRecord() {
        assertEquals("volume_mark:ABC", volumeMarkKey("ABC"))
        val prefs = mapOf(volumeMarkKey("ABC") to "live")
        assertTrue(DeviceCodec.decodeAll(prefs).isEmpty())
    }

    @Test
    fun storedMarkRoundTrips() {
        for (mark in VolumeMark.entries) assertEquals(mark, decodeVolumeMark(encodeVolumeMark(mark)))
        assertNull(encodeVolumeMark(VolumeMark.UNKNOWN)) // unknown = key removed
        assertEquals("live", encodeVolumeMark(VolumeMark.LIVE))
        assertEquals("static_seen", encodeVolumeMark(VolumeMark.STATIC_SEEN))
        assertEquals(VolumeMark.UNKNOWN, decodeVolumeMark(null))
        assertEquals(VolumeMark.UNKNOWN, decodeVolumeMark("garbage"))
        assertEquals(VolumeMark.UNKNOWN, decodeVolumeMark("unknown"))
    }

    // --- Slider decision: announced capabilities x stored mark ---

    @Test
    fun decisionTable() {
        val none = VolumeCapabilities.NONE
        val rel = VolumeCapabilities.RELATIVE
        val abs = VolumeCapabilities.ABSOLUTE
        val both = VolumeCapabilities.BOTH
        val expected = mapOf(
            // Relative-only / no volume (HDMI-CEC): never, whatever was seen before.
            rel to listOf(false, false, false, false),
            none to listOf(false, false, false, false),
            // Absolute: yes, unless presses were seen not to move this TV's level.
            abs to listOf(true, true, true, false),
            both to listOf(true, true, true, false),
            // Unknown (no AirPlay pairing / not announced): hidden until the level was seen moving.
            null to listOf(false, true, false, false),
        )
        val marks = listOf(VolumeMark.UNKNOWN, VolumeMark.LIVE, VolumeMark.STATIC_ANNOUNCED, VolumeMark.STATIC_SEEN)
        for ((caps, row) in expected) {
            for ((i, mark) in marks.withIndex()) {
                assertEquals("caps=$caps mark=$mark", row[i], volumeSliderAllowed(caps, mark))
            }
        }
    }

    @Test
    fun announcedCapabilitiesUpdateTheMark() {
        // Relative-only: remembered so the slider stays hidden without the AirPlay link next time.
        assertEquals(VolumeMark.STATIC_ANNOUNCED, volumeMarkAfter(VolumeMark.UNKNOWN, VolumeCapabilities.RELATIVE))
        assertEquals(VolumeMark.STATIC_ANNOUNCED, volumeMarkAfter(VolumeMark.LIVE, VolumeCapabilities.NONE))
        // Absolute: live (the slider shows at once next time).
        assertEquals(VolumeMark.LIVE, volumeMarkAfter(VolumeMark.UNKNOWN, VolumeCapabilities.ABSOLUTE))
        assertEquals(VolumeMark.LIVE, volumeMarkAfter(VolumeMark.STATIC_ANNOUNCED, VolumeCapabilities.BOTH))
        // A level seen not to follow presses beats any announcement (no show-then-hide each connect).
        assertEquals(VolumeMark.STATIC_SEEN, volumeMarkAfter(VolumeMark.STATIC_SEEN, VolumeCapabilities.ABSOLUTE))
        assertEquals(VolumeMark.STATIC_SEEN, volumeMarkAfter(VolumeMark.STATIC_SEEN, VolumeCapabilities.RELATIVE))
        // Nothing announced: unchanged.
        for (m in VolumeMark.entries) assertEquals(m, volumeMarkAfter(m, null as VolumeCapabilities?))
    }

    @Test
    fun detectorChangesUpdateTheMark() {
        // Level moved: live, unless the TV announces relative-only volume right now.
        assertEquals(VolumeMark.LIVE, volumeMarkAfter(VolumeMark.UNKNOWN, Change.MOVED, null))
        assertEquals(VolumeMark.LIVE, volumeMarkAfter(VolumeMark.STATIC_SEEN, Change.MOVED, null))
        assertEquals(VolumeMark.LIVE, volumeMarkAfter(VolumeMark.STATIC_ANNOUNCED, Change.MOVED, null))
        assertEquals(VolumeMark.LIVE, volumeMarkAfter(VolumeMark.STATIC_SEEN, Change.MOVED, VolumeCapabilities.ABSOLUTE))
        assertEquals(VolumeMark.STATIC_ANNOUNCED, volumeMarkAfter(VolumeMark.STATIC_ANNOUNCED, Change.MOVED, VolumeCapabilities.RELATIVE))
        // Presses didn't move it: static, whatever was believed.
        for (m in VolumeMark.entries) {
            assertEquals(VolumeMark.STATIC_SEEN, volumeMarkAfter(m, Change.MARK, null))
            assertEquals(VolumeMark.STATIC_SEEN, volumeMarkAfter(m, Change.MARK, VolumeCapabilities.ABSOLUTE))
        }
        for (m in VolumeMark.entries) assertEquals(m, volumeMarkAfter(m, null as Change?, null))
    }

    /** Replays a session the way RemoteViewModel feeds it; returns whether the slider shows after each step. */
    private class Session(var mark: VolumeMark, val caps: VolumeCapabilities?) {
        val d = VolumeStaticDetector(mark == VolumeMark.STATIC_SEEN)
        val shown = mutableListOf<Boolean>()
        init { mark = volumeMarkAfter(mark, caps); record() }
        fun level(l: Float) { apply(d.onLevel(l)) }
        fun press(up: Boolean, at: Long) { d.onPress(up, at) }
        fun settle(at: Long) { apply(d.check(at)) }
        private fun apply(c: Change?) { mark = volumeMarkAfter(mark, c, caps); record() }
        private fun record() { shown += volumeSliderAllowed(caps, mark) }
    }

    @Test
    fun relativeWithStaticLevelNeverShows() {
        val s = Session(VolumeMark.UNKNOWN, VolumeCapabilities.RELATIVE)
        s.level(0.48f)
        s.press(up = true, at = 0); s.press(up = true, at = 300); s.settle(2_000)
        assertTrue(s.shown.none { it })
        assertEquals(VolumeMark.STATIC_SEEN, s.mark)
        // Next connect without the AirPlay link: still hidden.
        val next = Session(s.mark, null)
        next.level(0.48f)
        assertTrue(next.shown.none { it })
    }

    @Test
    fun absoluteWithFollowingLevelShowsAtOnceAndStays() {
        val s = Session(VolumeMark.UNKNOWN, VolumeCapabilities.ABSOLUTE)
        s.level(0.30f)
        s.press(up = true, at = 0); s.level(0.35f); s.press(up = true, at = 300); s.level(0.40f); s.settle(2_000)
        assertTrue(s.shown.all { it })
        assertEquals(VolumeMark.LIVE, s.mark)
    }

    @Test
    fun unknownAppearsOnlyAfterTheLevelMovesThenStaysAfterRelaunch() {
        val s = Session(VolumeMark.UNKNOWN, null)
        s.level(0.30f)
        assertEquals(listOf(false, false), s.shown) // hidden by default
        s.press(up = true, at = 0)
        s.level(0.35f) // the level followed the press
        assertEquals(listOf(false, false, true), s.shown)
        assertEquals(VolumeMark.LIVE, s.mark)
        // Relaunch: shown from the start, before any press.
        val next = Session(s.mark, null)
        assertEquals(listOf(true), next.shown)
        next.level(0.35f)
        assertTrue(next.shown.all { it })
    }

    @Test
    fun unknownWithStaticLevelNeverShows() {
        val s = Session(VolumeMark.UNKNOWN, null)
        s.level(0.48f)
        s.press(up = false, at = 0); s.press(up = false, at = 300); s.settle(2_000)
        s.level(0.48f)
        assertTrue(s.shown.none { it })
        assertEquals(VolumeMark.STATIC_SEEN, s.mark)
    }

    @Test
    fun liveTvThatStopsFollowingHidesQuietly() {
        // Safety net only: e.g. the Apple TV's audio was switched from a speaker to HDMI-CEC.
        val s = Session(VolumeMark.LIVE, null)
        s.level(0.48f)
        s.press(up = true, at = 0); s.press(up = true, at = 300); s.settle(1_800)
        assertEquals(listOf(true, true, false), s.shown)
        assertEquals(VolumeMark.STATIC_SEEN, s.mark)
        // Next connect, even with absolute volume announced: stays hidden until the level moves.
        val next = Session(s.mark, VolumeCapabilities.ABSOLUTE)
        next.level(0.48f)
        assertEquals(listOf(false, false), next.shown)
        next.level(0.52f)
        assertEquals(listOf(false, false, true), next.shown)
    }
}
