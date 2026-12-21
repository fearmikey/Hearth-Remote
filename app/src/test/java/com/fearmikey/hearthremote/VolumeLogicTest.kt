package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.remote.VolumeSendThrottle
import com.fearmikey.hearthremote.remote.shownVolume
import com.fearmikey.hearthremote.remote.volumePercent
import com.fearmikey.hearthremote.remote.volumeSettled
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeLogicTest {
    @Test
    fun dragSendsAtMostOneLevelPerInterval() {
        val t = VolumeSendThrottle(intervalMs = 150)
        assertEquals(0.20f, t.onDrag(0.20f, 1_000))
        assertNull(t.onDrag(0.25f, 1_050)) // too soon
        assertNull(t.onDrag(0.30f, 1_149))
        assertEquals(0.35f, t.onDrag(0.35f, 1_150))
        assertNull(t.onDrag(0.36f, 1_200))
        assertEquals(0.50f, t.onDrag(0.50f, 1_400))
    }

    @Test
    fun tinyMovesAreSkipped() {
        val t = VolumeSendThrottle(intervalMs = 150, minStep = 0.01f)
        assertEquals(0.40f, t.onDrag(0.40f, 0))
        assertNull(t.onDrag(0.405f, 500))
        assertEquals(0.42f, t.onDrag(0.42f, 700))
    }

    @Test
    fun releaseAlwaysSendsTheFinalLevelOnce() {
        val t = VolumeSendThrottle(intervalMs = 150)
        assertEquals(0.20f, t.onDrag(0.20f, 0))
        assertNull(t.onDrag(0.27f, 40)) // throttled away...
        assertEquals(0.27f, t.onRelease(0.27f, 60)) // ...but the release sends it
        // Release right after a sent level: nothing new to send.
        assertEquals(0.60f, t.onDrag(0.60f, 1_000))
        assertNull(t.onRelease(0.60f, 1_010))
        // A tap on the track (no drag) sends on release; the next drag starts fresh.
        assertEquals(0.80f, t.onRelease(0.80f, 2_000))
        assertEquals(0.81f, t.onDrag(0.81f, 2_001))
    }

    @Test
    fun optimisticLevelUntilTheTvSettles() {
        assertNull(shownVolume(reported = null, optimistic = 0.5f)) // TV doesn't report: no slider
        assertEquals(0.3f, shownVolume(reported = 0.3f, optimistic = null))
        assertEquals(0.5f, shownVolume(reported = 0.3f, optimistic = 0.5f))
        assertTrue(volumeSettled(reported = 0.49f, target = 0.5f))
        assertFalse(volumeSettled(reported = 0.3f, target = 0.5f))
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
