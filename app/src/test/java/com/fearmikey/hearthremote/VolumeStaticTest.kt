package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.data.DeviceCodec
import com.fearmikey.hearthremote.data.volumeStaticKey
import com.fearmikey.hearthremote.remote.VolumeStaticDetector
import com.fearmikey.hearthremote.remote.VolumeStaticDetector.Change
import com.fearmikey.hearthremote.remote.VolumeStepper
import com.fearmikey.hearthremote.remote.VolumeStepper.Action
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
        d.onLevel(0.48f)
        d.onPress(up = false, nowMs = 0)
        d.onLevel(0.46f)
        d.onPress(up = false, nowMs = 300)
        d.onPress(up = false, nowMs = 600)
        d.onLevel(0.44f)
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
        assertEquals(Change.CLEAR, d.onLevel(0.30f)) // e.g. switched to an AirPlay speaker
        assertFalse(d.static)
        assertNull(d.onLevel(0.32f)) // cleared once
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
        assertEquals(Change.CLEAR, d.onLevel(0.40f))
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
        assertEquals("volume_static:ABC", volumeStaticKey("ABC"))
        val prefs = mapOf(volumeStaticKey("ABC") to true)
        assertTrue(DeviceCodec.decodeAll(prefs).isEmpty())
    }
}
