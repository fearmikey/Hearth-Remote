package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.core.api.MediaCommand
import com.fearmikey.hearthremote.core.api.NowPlaying
import com.fearmikey.hearthremote.core.api.PlaybackState
import com.fearmikey.hearthremote.core.api.PowerState
import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.outside.CARD_COMMAND_GRACE_MS
import com.fearmikey.hearthremote.outside.CARD_IDLE_GRACE_MS
import com.fearmikey.hearthremote.outside.CARD_PAUSE_MS
import com.fearmikey.hearthremote.outside.CardTimer
import com.fearmikey.hearthremote.outside.NowPlayingLink
import com.fearmikey.hearthremote.outside.OutsideAction
import com.fearmikey.hearthremote.outside.OutsideConnection
import com.fearmikey.hearthremote.outside.intentActionFor
import com.fearmikey.hearthremote.outside.outsideActionFor
import com.fearmikey.hearthremote.outside.SessionState
import com.fearmikey.hearthremote.outside.TvActivity
import com.fearmikey.hearthremote.outside.TvCommand
import com.fearmikey.hearthremote.outside.commandFor
import com.fearmikey.hearthremote.outside.graceContent
import com.fearmikey.hearthremote.outside.isTransport
import com.fearmikey.hearthremote.outside.outsideContent
import com.fearmikey.hearthremote.outside.showCardOnLeave
import com.fearmikey.hearthremote.outside.tvActivity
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

    private fun activity(
        np: NowPlaying?,
        conn: OutsideConnection = OutsideConnection.CONNECTED,
        power: PowerState = PowerState.ON,
        link: NowPlayingLink = NowPlayingLink.CONNECTED,
    ) = tvActivity(conn, power, link, np)

    @Test
    fun activityFromNowPlaying() {
        assertEquals(TvActivity.PLAYING, activity(song))
        // Playing without a title still counts (some apps send no metadata).
        assertEquals(TvActivity.PLAYING, activity(NowPlaying(state = PlaybackState.PLAYING)))
        assertEquals(TvActivity.PAUSED, activity(song.copy(state = PlaybackState.PAUSED)))
        assertEquals(TvActivity.PAUSED, activity(song.copy(state = PlaybackState.LOADING)))
        assertEquals(TvActivity.PAUSED, activity(song.copy(state = PlaybackState.UNKNOWN)))
        // Nothing loaded: no title, stopped, nothing at all.
        assertEquals(TvActivity.IDLE, activity(NowPlaying(state = PlaybackState.PAUSED)))
        assertEquals(TvActivity.IDLE, activity(song.copy(title = " ", state = PlaybackState.PAUSED)))
        assertEquals(TvActivity.IDLE, activity(song.copy(state = PlaybackState.STOPPED)))
        assertEquals(TvActivity.IDLE, activity(NowPlaying()))
        assertEquals(TvActivity.IDLE, activity(null))
    }

    @Test
    fun activityAsleepUnpairedAndConnecting() {
        // The owner's case: "Wall Art · Asleep" with nothing playing.
        assertEquals(TvActivity.ASLEEP, activity(song, conn = OutsideConnection.ASLEEP))
        assertEquals(TvActivity.ASLEEP, activity(song, power = PowerState.OFF))
        // Unknown power (TV doesn't report it) doesn't block.
        assertEquals(TvActivity.PLAYING, activity(song, power = PowerState.UNKNOWN))
        // ...and an unknown power state while the TV switches items is idle (grace), not asleep.
        assertEquals(TvActivity.IDLE, activity(NowPlaying(state = PlaybackState.STOPPED), power = PowerState.UNKNOWN))
        // No "Show what's playing" pairing: no playback info, never a card.
        assertEquals(TvActivity.IDLE, activity(null, link = NowPlayingLink.UNPAIRED))
        assertEquals(TvActivity.RECONNECTING, activity(null, link = NowPlayingLink.CONNECTING))
        assertEquals(TvActivity.LOST, activity(null, link = NowPlayingLink.FAILED))
        assertEquals(TvActivity.RECONNECTING, activity(song, conn = OutsideConnection.CONNECTING))
        assertEquals(TvActivity.LOST, activity(song, conn = OutsideConnection.DISCONNECTED))
    }

    @Test
    fun cardOnLeaveOnlyWhenSomethingIsLoadedAndNeverInTheForeground() {
        for (a in TvActivity.entries) {
            assertFalse("foreground $a", showCardOnLeave(appInForeground = true, activity = a))
        }
        assertTrue(showCardOnLeave(false, TvActivity.PLAYING))
        assertTrue(showCardOnLeave(false, TvActivity.PAUSED))
        assertFalse(showCardOnLeave(false, TvActivity.IDLE))
        assertFalse(showCardOnLeave(false, TvActivity.ASLEEP))
        assertFalse(showCardOnLeave(false, TvActivity.RECONNECTING))
        assertFalse(showCardOnLeave(false, TvActivity.LOST))
    }

    @Test
    fun cardGoesAtOnceWhenTheTvSleepsOrTheAppOpens() {
        val clock = Clock()
        val asleep = CardTimer(clock::now)
        assertTrue(asleep.keep(false, TvActivity.PAUSED))
        assertFalse(asleep.keep(false, activity(song, power = PowerState.OFF)))
        val opened = CardTimer(clock::now)
        assertTrue(opened.keep(false, TvActivity.PLAYING))
        assertFalse(opened.keep(true, TvActivity.PLAYING))
        // Asleep wins even right after a Next from the notification.
        val skipped = CardTimer(clock::now)
        assertTrue(skipped.keep(false, TvActivity.PLAYING))
        skipped.onCommand()
        assertTrue(skipped.keep(false, TvActivity.IDLE))
        assertFalse(skipped.keep(false, TvActivity.ASLEEP))
    }

    /** The owner's case: Next on the lock-screen player while Swiftfin plays an episode. */
    @Test
    fun skipSequenceKeepsTheCard() {
        val clock = Clock()
        val p = CardTimer(clock::now)
        val episode = song.copy(title = "Silicon Valley S3:E6", artist = "Swiftfin")
        assertTrue(p.keep(false, activity(episode)))
        p.onCommand() // Next
        clock.t = 300
        assertTrue(p.keep(false, activity(NowPlaying(state = PlaybackState.STOPPED))))
        assertTrue(p.inGrace)
        clock.t = 3_300
        assertTrue(p.keep(false, activity(NowPlaying(state = PlaybackState.LOADING))))
        clock.t = 4_300
        assertTrue(p.keep(false, activity(episode.copy(title = "Silicon Valley S3:E7"))))
        assertFalse(p.inGrace)
        assertNull(p.nextDeadline())
        // Much later, a plain stop still gets the normal 15 s (the old command no longer counts).
        clock.t = 600_000
        assertTrue(p.keep(false, TvActivity.IDLE))
        clock.t = 600_000 + CARD_IDLE_GRACE_MS - 1
        assertTrue(p.keep(false, TvActivity.IDLE))
        clock.t = 600_000 + CARD_IDLE_GRACE_MS
        assertFalse(p.keep(false, TvActivity.IDLE))
    }

    @Test
    fun stopWithoutResumeRemovesTheCardAfterFifteenSeconds() {
        val clock = Clock(1_000)
        val p = CardTimer(clock::now)
        assertTrue(p.keep(false, TvActivity.PLAYING))
        assertTrue(p.keep(false, TvActivity.IDLE))
        assertEquals(1_000 + CARD_IDLE_GRACE_MS, p.nextDeadline())
        clock.t = 1_000 + CARD_IDLE_GRACE_MS - 1
        assertTrue(p.keep(false, TvActivity.IDLE))
        // Loading with a title (something loaded) ends the grace; idle again starts a new one.
        clock.t = 10_000
        assertTrue(p.keep(false, TvActivity.PAUSED))
        assertTrue(p.keep(false, TvActivity.IDLE))
        clock.t = 10_000 + CARD_IDLE_GRACE_MS
        assertFalse(p.keep(false, TvActivity.IDLE))
    }

    @Test
    fun afterACommandTheGraceIsThirtySecondsFromTheCommand() {
        val clock = Clock()
        val p = CardTimer(clock::now)
        assertTrue(p.keep(false, TvActivity.PLAYING))
        clock.t = 2_000
        p.onCommand()
        clock.t = 5_000
        assertTrue(p.keep(false, TvActivity.IDLE))
        assertEquals(2_000 + CARD_COMMAND_GRACE_MS, p.nextDeadline())
        clock.t = 2_000 + CARD_COMMAND_GRACE_MS - 1
        assertTrue(p.keep(false, TvActivity.IDLE))
        clock.t = 2_000 + CARD_COMMAND_GRACE_MS
        assertFalse(p.keep(false, TvActivity.IDLE))
        // An idle that starts late after the command still gets its full 15 s.
        val late = CardTimer(clock::now)
        clock.t = 0
        assertTrue(late.keep(false, TvActivity.PLAYING))
        late.onCommand()
        clock.t = 25_000
        assertTrue(late.keep(false, TvActivity.IDLE))
        clock.t = 25_000 + CARD_IDLE_GRACE_MS - 1
        assertTrue(late.keep(false, TvActivity.IDLE))
        clock.t = 25_000 + CARD_IDLE_GRACE_MS
        assertFalse(late.keep(false, TvActivity.IDLE))
    }

    @Test
    fun nextWhilePausedDoesNotHitThePauseTimeout() {
        val clock = Clock()
        val p = CardTimer(clock::now)
        assertTrue(p.keep(false, TvActivity.PAUSED))
        clock.t = CARD_PAUSE_MS - 1_000
        p.onCommand()
        assertTrue(p.keep(false, TvActivity.IDLE))
        clock.t = CARD_PAUSE_MS + 5_000
        assertTrue(p.keep(false, TvActivity.IDLE))
        assertTrue(p.keep(false, TvActivity.PLAYING))
    }

    @Test
    fun graceContentKeepsTheLastItemWithTransport() {
        val playing = outsideContent("Wall Art", song, OutsideConnection.CONNECTED, "Connected")
        val idle = outsideContent("Wall Art", NowPlaying(state = PlaybackState.STOPPED), OutsideConnection.CONNECTED, "Connected")
        val g = graceContent(idle, playing, "Loading…")
        assertEquals(playing.title, g.title)
        assertEquals("Loading…", g.text)
        assertEquals("Wall Art", g.subText)
        assertEquals(SessionState.BUFFERING, g.state)
        assertTrue(g.hasTransport)
        assertEquals(0f, g.rate)
        assertNull(g.positionMs)
        // Nothing titled seen yet: the TV name and "Loading…".
        val n = graceContent(idle, null, "Loading…")
        assertEquals("Wall Art", n.title)
        assertEquals("Loading…", n.text)
        assertTrue(n.hasTransport)
        assertTrue(isTransport(OutsideAction.NEXT) && isTransport(OutsideAction.PREVIOUS) && isTransport(OutsideAction.PLAY_PAUSE))
        assertFalse(isTransport(OutsideAction.VOLUME_UP) || isTransport(OutsideAction.DISCONNECT))
    }

    @Test
    fun pausedCardStaysTenMinutes() {
        val clock = Clock()
        val p = CardTimer(clock::now)
        assertTrue(p.keep(false, TvActivity.PAUSED))
        clock.t = CARD_PAUSE_MS - 1
        assertTrue(p.keep(false, TvActivity.PAUSED))
        clock.t = CARD_PAUSE_MS
        assertFalse(p.keep(false, TvActivity.PAUSED))
    }

    @Test
    fun resumingResetsThePauseTimer() {
        val clock = Clock()
        val p = CardTimer(clock::now)
        assertTrue(p.keep(false, TvActivity.PAUSED))
        clock.t = 9 * 60_000L
        assertTrue(p.keep(false, TvActivity.PLAYING))
        clock.t = 30 * 60_000L
        assertTrue(p.keep(false, TvActivity.PLAYING))
        assertTrue(p.keep(false, TvActivity.PAUSED))
        clock.t = 30 * 60_000L + CARD_PAUSE_MS - 1
        assertTrue(p.keep(false, TvActivity.PAUSED))
        clock.t = 30 * 60_000L + CARD_PAUSE_MS
        assertFalse(p.keep(false, TvActivity.PAUSED))
    }

    @Test
    fun reconnectingKeepsThePauseClockRunning() {
        val clock = Clock()
        val p = CardTimer(clock::now, pauseMs = 60_000)
        assertTrue(p.keep(false, TvActivity.PAUSED))
        clock.t = 30_000
        assertTrue(p.keep(false, TvActivity.RECONNECTING))
        clock.t = 59_999
        assertTrue(p.keep(false, TvActivity.PAUSED))
        clock.t = 60_000
        assertFalse(p.keep(false, TvActivity.RECONNECTING))
    }

    @Test
    fun lostConnectionGivesUpAfterFiveSeconds() {
        val clock = Clock()
        val p = CardTimer(clock::now)
        assertTrue(p.keep(false, TvActivity.PLAYING))
        assertTrue(p.keep(false, TvActivity.LOST))
        // The automatic reconnect is in flight: connecting never counts as lost.
        clock.t = 1_000
        assertTrue(p.keep(false, TvActivity.RECONNECTING))
        clock.t = 21_000
        assertTrue(p.keep(false, TvActivity.LOST))
        clock.t = 25_999
        assertTrue(p.keep(false, TvActivity.LOST))
        clock.t = 26_000
        assertFalse(p.keep(false, TvActivity.LOST))
    }

    @Test
    fun launchStackOpensThePairedRemoteOnTopOfHome() {
        val paired = setOf("tv1")
        assertEquals(listOf("home", "remote:tv1"), BackStack.forLaunch("tv1") { it in paired })
        assertEquals(listOf("home"), BackStack.forLaunch("forgotten") { it in paired })
    }
}
