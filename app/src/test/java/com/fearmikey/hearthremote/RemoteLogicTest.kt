package com.fearmikey.hearthremote

import android.view.KeyEvent
import com.fearmikey.hearthremote.core.api.LaunchableApp
import com.fearmikey.hearthremote.core.api.NowPlaying
import com.fearmikey.hearthremote.core.api.PlaybackState
import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.remote.classifySwipe
import com.fearmikey.hearthremote.remote.extrapolatePosition
import com.fearmikey.hearthremote.remote.filterApps
import com.fearmikey.hearthremote.remote.formatTime
import com.fearmikey.hearthremote.remote.isTap
import com.fearmikey.hearthremote.remote.padPoint
import com.fearmikey.hearthremote.remote.progressFraction
import com.fearmikey.hearthremote.remote.volumeKeyToRemote
import com.fearmikey.hearthremote.ui.BackStack
import com.fearmikey.hearthremote.ui.pairing.sanitizePin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteLogicTest {
    @Test
    fun padMappingScalesAndClamps() {
        assertEquals(0 to 0, padPoint(0f, 0f, 400, 300))
        assertEquals(500 to 500, padPoint(200f, 150f, 400, 300))
        assertEquals(1000 to 1000, padPoint(400f, 300f, 400, 300))
        assertEquals(0 to 1000, padPoint(-20f, 900f, 400, 300))
        assertEquals(500 to 500, padPoint(10f, 10f, 0, 0))
    }

    @Test
    fun swipeClassification() {
        assertEquals(RemoteKey.RIGHT, classifySwipe(120f, 30f, 40f))
        assertEquals(RemoteKey.LEFT, classifySwipe(-120f, 30f, 40f))
        assertEquals(RemoteKey.DOWN, classifySwipe(10f, 90f, 40f))
        assertEquals(RemoteKey.UP, classifySwipe(-10f, -90f, 40f))
        assertNull(classifySwipe(20f, -30f, 40f))
    }

    @Test
    fun tapDetection() {
        assertTrue(isTap(3f, -4f, 120, slop = 16f))
        assertFalse(isTap(30f, 0f, 120, slop = 16f))
        assertFalse(isTap(0f, 0f, 900, slop = 16f))
    }

    private val np = NowPlaying(
        title = "t", state = PlaybackState.PLAYING, durationSec = 200.0, positionSec = 10.0,
        positionTimestampMs = 1_000_000, rate = 1.0,
    )

    @Test
    fun progressExtrapolation() {
        assertEquals(15.0, extrapolatePosition(np, 1_005_000)!!, 1e-9)
        assertEquals(20.0, extrapolatePosition(np.copy(rate = 2.0), 1_005_000)!!, 1e-9)
        assertEquals(10.0, extrapolatePosition(np.copy(state = PlaybackState.PAUSED), 1_500_000)!!, 1e-9)
        assertEquals(200.0, extrapolatePosition(np, 9_000_000)!!, 1e-9)              // clamped to duration
        assertEquals(10.0, extrapolatePosition(np, 900_000)!!, 1e-9)                  // clock behind: no rewind
        assertEquals(10.0, extrapolatePosition(np.copy(positionTimestampMs = 0), 2_000_000)!!, 1e-9)
        assertNull(extrapolatePosition(np.copy(positionSec = null), 1_005_000))
        assertEquals(1010.0, extrapolatePosition(np.copy(durationSec = null), 2_000_000)!!, 1e-9) // live: no clamp
    }

    @Test
    fun progressFractionAndTime() {
        assertEquals(0.25f, progressFraction(50.0, 200.0)!!, 1e-6f)
        assertEquals(1f, progressFraction(500.0, 200.0)!!, 1e-6f)
        assertNull(progressFraction(5.0, null))
        assertNull(progressFraction(5.0, 0.0))
        assertEquals("0:00", formatTime(null))
        assertEquals("3:05", formatTime(185.9))
        assertEquals("1:02:03", formatTime(3723.0))
    }

    @Test
    fun volumeKeysAndAppFilter() {
        assertEquals(RemoteKey.VOLUME_UP, volumeKeyToRemote(KeyEvent.KEYCODE_VOLUME_UP))
        assertEquals(RemoteKey.VOLUME_DOWN, volumeKeyToRemote(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertNull(volumeKeyToRemote(KeyEvent.KEYCODE_VOLUME_MUTE))
        val apps = listOf(LaunchableApp("com.apple.TVMusic", "Music"), LaunchableApp("com.example.campfire", "Campfire"), LaunchableApp("com.apple.TVWatchList", "TV"))
        assertEquals(listOf("Campfire", "Music", "TV"), filterApps(apps, "", { it.name }, { it.bundleId }).map { it.name })
        assertEquals(listOf("Music", "TV"), filterApps(apps, " APPLE ", { it.name }, { it.bundleId }).map { it.name })
        assertEquals(listOf("Campfire"), filterApps(apps, "camp", { it.name }, { it.bundleId }).map { it.name })
    }

    @Test
    fun backStackAndPin() {
        val s = BackStack.push(listOf("home"), "pair:x")
        assertEquals(listOf("home", "pair:x"), s)
        assertEquals(s, BackStack.push(s, "pair:x"))
        assertEquals(listOf("home", "remote:x"), BackStack.replaceTop(s, "remote:x"))
        assertEquals(listOf("home"), BackStack.pop(s))
        assertEquals(listOf("home"), BackStack.pop(listOf("home")))
        assertEquals("1234", sanitizePin(" 12-34 5"))
        assertEquals("", sanitizePin("abc"))
    }
}
