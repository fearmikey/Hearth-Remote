package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.core.api.MediaCommand
import com.fearmikey.hearthremote.core.api.NowPlaying
import com.fearmikey.hearthremote.core.api.PlaybackState
import com.fearmikey.hearthremote.core.api.PowerState
import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.outside.AutoStopPolicy
import com.fearmikey.hearthremote.outside.OutsideAction
import com.fearmikey.hearthremote.outside.OutsideConnection
import com.fearmikey.hearthremote.outside.intentActionFor
import com.fearmikey.hearthremote.outside.outsideActionFor
import com.fearmikey.hearthremote.outside.SessionSnapshot
import com.fearmikey.hearthremote.outside.SessionState
import com.fearmikey.hearthremote.outside.StopReason
import com.fearmikey.hearthremote.outside.TvCommand
import com.fearmikey.hearthremote.outside.commandFor
import com.fearmikey.hearthremote.outside.outsideContent
import com.fearmikey.hearthremote.outside.volumeDirectionToAction
import com.fearmikey.hearthremote.ui.BackStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutsideLogicTest {
    @Test
    fun actionsMapToTvCommands() {
        assertEquals(TvCommand.Media(MediaCommand.PREVIOUS), commandFor(OutsideAction.PREVIOUS, null))
        assertEquals(TvCommand.Media(MediaCommand.NEXT), commandFor(OutsideAction.NEXT, PlaybackState.PLAYING))
        assertEquals(TvCommand.Key(RemoteKey.VOLUME_UP), commandFor(OutsideAction.VOLUME_UP, null))
        assertEquals(TvCommand.Key(RemoteKey.VOLUME_DOWN), commandFor(OutsideAction.VOLUME_DOWN, null))
        assertEquals(TvCommand.Disconnect, commandFor(OutsideAction.DISCONNECT, PlaybackState.PLAYING))
    }

    @Test
    fun playPauseIsExplicitOnlyWhenTheStateIsKnown() {
        assertEquals(TvCommand.Media(MediaCommand.PAUSE), commandFor(OutsideAction.PLAY_PAUSE, PlaybackState.PLAYING))
        assertEquals(TvCommand.Media(MediaCommand.PLAY), commandFor(OutsideAction.PLAY_PAUSE, PlaybackState.PAUSED))
        for (s in listOf(null, PlaybackState.UNKNOWN, PlaybackState.LOADING, PlaybackState.STOPPED)) {
            assertEquals(TvCommand.Key(RemoteKey.PLAY_PAUSE), commandFor(OutsideAction.PLAY_PAUSE, s))
        }
    }

    @Test
    fun volumeDirections() {
        assertEquals(OutsideAction.VOLUME_UP, volumeDirectionToAction(1))
        assertEquals(OutsideAction.VOLUME_DOWN, volumeDirectionToAction(-1))
        assertNull(volumeDirectionToAction(0))
    }

    @Test
    fun notificationIntentActionsRoundTrip() {
        for (a in OutsideAction.entries) {
            assertEquals(a, outsideActionFor(intentActionFor(a)))
        }
        assertEquals("com.fearmikey.hearthremote.action.PLAY_PAUSE", intentActionFor(OutsideAction.PLAY_PAUSE))
        assertNull(outsideActionFor("com.fearmikey.hearthremote.action.KEEP"))
        assertNull(outsideActionFor("PLAY_PAUSE"))
        assertNull(outsideActionFor(null))
    }

    private val song = NowPlaying(
        title = "Hearth Test Song", artist = "The Fakes", album = "Fake Album", state = PlaybackState.PLAYING,
        durationSec = 200.5, positionSec = 12.0, positionTimestampMs = 1_000, rate = 1.0,
    )

    @Test
    fun metadataWithNowPlaying() {
        val c = outsideContent("Wall Art", song, OutsideConnection.CONNECTED, "Connected")
        assertEquals("Hearth Test Song", c.title)
        assertEquals("The Fakes", c.text)
        assertEquals("Wall Art", c.subText)
        assertEquals("Fake Album", c.album)
        assertEquals(200_500L, c.durationMs)
        assertEquals(12_000L, c.positionMs)
        assertEquals(1_000L, c.positionTimestampMs)
        assertEquals(1f, c.rate)
        assertEquals(SessionState.PLAYING, c.state)
        assertTrue(c.hasTransport)
    }

    @Test
    fun metadataFallsBackToAppNameAndPausedRate() {
        val c = outsideContent("Den", song.copy(artist = " ", appName = "Music", state = PlaybackState.PAUSED), OutsideConnection.CONNECTED, "Connected")
        assertEquals("Music", c.text)
        assertEquals(SessionState.PAUSED, c.state)
        assertEquals(0f, c.rate)
        assertEquals(SessionState.BUFFERING, outsideContent("Den", song.copy(state = PlaybackState.LOADING), OutsideConnection.CONNECTED, "").state)
    }

    @Test
    fun metadataWithoutNowPlayingShowsTvAndStatus() {
        val c = outsideContent("Wall Art", null, OutsideConnection.CONNECTED, "Connected")
        assertEquals("Wall Art", c.title)
        assertEquals("Connected", c.text)
        assertNull(c.subText)
        assertNull(c.durationMs)
        assertFalse(c.hasTransport)
        assertEquals(SessionState.PAUSED, c.state)
        // Now playing connected but nothing loaded: TV name, but skip buttons are offered.
        assertTrue(outsideContent("Wall Art", NowPlaying(), OutsideConnection.CONNECTED, "Connected").hasTransport)
        assertEquals(SessionState.CONNECTING, outsideContent("Wall Art", null, OutsideConnection.CONNECTING, "Connecting").state)
        assertEquals(SessionState.STOPPED, outsideContent("Wall Art", song, OutsideConnection.DISCONNECTED, "").state)
    }

    private class Clock(var t: Long = 0) { fun now() = t }

    private fun snap(conn: OutsideConnection = OutsideConnection.CONNECTED, power: PowerState = PowerState.ON, playing: Boolean = false) =
        SessionSnapshot(conn, power, playing)

    @Test
    fun stopsAfterFifteenMinutesWithNothingPlaying() {
        val clock = Clock()
        val p = AutoStopPolicy(clock::now)
        assertNull(p.check(snap()))
        clock.t = 14 * 60_000L
        assertNull(p.check(snap()))
        clock.t = 15 * 60_000L
        assertEquals(StopReason.IDLE, p.check(snap()))
    }

    @Test
    fun playingResetsTheIdleTimer() {
        val clock = Clock()
        val p = AutoStopPolicy(clock::now)
        clock.t = 10 * 60_000L
        assertNull(p.check(snap(playing = true)))
        clock.t = 24 * 60_000L
        assertNull(p.check(snap()))
        clock.t = 25 * 60_000L
        assertEquals(StopReason.IDLE, p.check(snap()))
    }

    @Test
    fun stopsAfterTwoMinutesAsleep() {
        val clock = Clock()
        val p = AutoStopPolicy(clock::now)
        clock.t = 1_000
        assertNull(p.check(snap(power = PowerState.OFF)))
        clock.t = 61_000
        assertNull(p.check(snap(power = PowerState.OFF)))
        // Woke up: the timer starts over.
        clock.t = 62_000
        assertNull(p.check(snap(power = PowerState.ON, playing = true)))
        clock.t = 63_000
        assertNull(p.check(snap(power = PowerState.OFF)))
        clock.t = 63_000 + 119_999
        assertNull(p.check(snap(power = PowerState.OFF)))
        clock.t = 63_000 + 120_000
        assertEquals(StopReason.ASLEEP, p.check(snap(power = PowerState.OFF)))
    }

    @Test
    fun stopsWhenTheConnectionStaysLost() {
        val clock = Clock()
        val p = AutoStopPolicy(clock::now)
        assertNull(p.check(snap(OutsideConnection.DISCONNECTED)))
        // The automatic reconnect is in flight: connecting never counts as lost.
        clock.t = 1_000
        assertNull(p.check(snap(OutsideConnection.CONNECTING)))
        clock.t = 21_000
        assertNull(p.check(snap(OutsideConnection.DISCONNECTED)))
        clock.t = 25_999
        assertNull(p.check(snap(OutsideConnection.DISCONNECTED)))
        clock.t = 26_000
        assertEquals(StopReason.CONNECTION_LOST, p.check(snap(OutsideConnection.DISCONNECTED)))
    }

    @Test
    fun launchStackOpensThePairedRemoteOnTopOfHome() {
        val paired = setOf("tv1")
        assertEquals(listOf("home", "remote:tv1"), BackStack.forLaunch("tv1") { it in paired })
        assertEquals(listOf("home"), BackStack.forLaunch("forgotten") { it in paired })
    }
}
