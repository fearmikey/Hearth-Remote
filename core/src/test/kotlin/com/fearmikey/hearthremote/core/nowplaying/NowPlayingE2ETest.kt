package com.fearmikey.hearthremote.core.nowplaying

import com.fearmikey.hearthremote.core.api.ConnectionState
import com.fearmikey.hearthremote.core.api.HearthCore
import com.fearmikey.hearthremote.core.api.NowPlaying
import com.fearmikey.hearthremote.core.api.NowPlayingSource
import com.fearmikey.hearthremote.core.api.PlaybackState
import com.fearmikey.hearthremote.core.crypto.randomBytes
import com.fearmikey.hearthremote.core.hap.HapCredentials
import com.fearmikey.hearthremote.core.hap.PairingException
import com.fearmikey.hearthremote.core.mrp.NowPlayingException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket
import java.nio.ByteBuffer

/**
 * Opt-in end-to-end test against tools/fakeatv/fake_airplay_mrp.py. Runs only when
 * HEARTH_FAKE_AIRPLAY=host:port is set (the fake's JSON control port is port + 1). The fake must be
 * freshly started with its defaults (PIN 2271, "Fake Song", red artwork); the test ends by telling
 * it to exit, to check that the loss is reported.
 */
class NowPlayingE2ETest {
    private val target: String? = System.getenv("HEARTH_FAKE_AIRPLAY")
    private val host get() = target!!.substringBeforeLast(':')
    private val port get() = target!!.substringAfterLast(':').toInt()

    private fun ctl(json: String): String =
        Socket(host, port + 1).use { s ->
            s.soTimeout = 5_000
            s.getOutputStream().write((json + "\n").toByteArray())
            BufferedReader(InputStreamReader(s.getInputStream())).readLine() ?: ""
        }

    private suspend fun NowPlayingSource.awaitNowPlaying(what: String, predicate: (NowPlaying) -> Boolean): NowPlaying =
        try {
            withTimeout(5_000) { nowPlaying.first { it != null && predicate(it) }!! }
        } catch (e: Exception) {
            throw AssertionError("timed out waiting for $what; last value ${nowPlaying.value}", e)
        }

    private fun pngWidth(png: ByteArray): Int {
        assertArrayEquals(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()), png.copyOf(4))
        return ByteBuffer.wrap(png, 16, 4).int
    }

    @Test
    fun pairConnectNowPlayingArtworkSeekUpdatesAndLoss() = runBlocking {
        assumeTrue("set HEARTH_FAKE_AIRPLAY=host:port to run", target != null)
        val name = "Hearth Remote (e2e)"

        // Wrong PIN is refused.
        HearthCore.airPlayPairing(host, port, name).use { p ->
            p.begin()
            try {
                p.finish("0000")
                fail("wrong PIN accepted")
            } catch (e: PairingException) {
                println("wrong PIN -> ${e.message}")
            }
        }

        // PIN pairing.
        val creds = HearthCore.airPlayPairing(host, port, name).use { p ->
            p.begin()
            p.finish("2271")
        }
        println("paired: $creds")
        assertTrue(ctl("""{"cmd":"state"}""").contains(String(creds.clientId)))

        // Credentials the fake does not know are refused at pair-verify.
        val bogus = HapCredentials(creds.ltpk, randomBytes(32), creds.deviceId, "BOGUS-CLIENT".toByteArray())
        try {
            HearthCore.connectNowPlaying(host, port, bogus, name).close()
            fail("unknown client accepted")
        } catch (e: NowPlayingException) {
            println("unknown client -> ${e.message}")
        }

        // Second, short-lived session: close() is idempotent and reports a clean close.
        HearthCore.connectNowPlaying(host, port, creds, name).let { s ->
            s.close()
            s.close()
            assertEquals(ConnectionState.Disconnected(null), s.connectionState.value)
        }

        val source = HearthCore.connectNowPlaying(host, port, creds, name)
        assertEquals(ConnectionState.Connected, source.connectionState.value)

        val np = source.awaitNowPlaying("initial state") { it.title != null }
        println("now playing: $np")
        assertEquals("Fake Song", np.title)
        assertEquals("Fake Artist", np.artist)
        assertEquals("Fake Album", np.album)
        assertEquals("com.apple.TVMusic", np.appBundleId)
        assertEquals("Music", np.appName)
        assertEquals(PlaybackState.PLAYING, np.state)
        assertEquals(240.0, np.durationSec!!, 0.001)
        assertEquals(1.0, np.rate, 0.0)
        assertEquals("art-1", np.artworkId)
        // Position extrapolated to "now" from the TV's timestamp is near the fake's clock.
        val nowPos = np.positionSec!! + (System.currentTimeMillis() - np.positionTimestampMs) / 1000.0 * np.rate
        val fakePos = Regex("\"position\": ([0-9.]+)").find(ctl("""{"cmd":"state"}"""))!!.groupValues[1].toDouble()
        assertEquals("extrapolated position vs fake clock", fakePos, nowPos, 1.0)

        val art = source.artwork(300)
        assertNotNull(art)
        assertEquals(300, pngWidth(art!!))
        assertTrue(source.artwork(300) === art) // cached for the same artwork id and width

        source.seek(100.0)
        val seeked = source.awaitNowPlaying("seek echo") { it.positionSec?.let { p -> p in 99.9..100.1 } == true }
        assertEquals(PlaybackState.PLAYING, seeked.state)
        assertTrue(ctl("""{"cmd":"state"}""").contains(""""seeks": [100.0]"""))

        // State change on the fake: new title, paused, new artwork.
        ctl("""{"cmd":"set","title":"Second Song","artist":"Other Artist","state":"paused","artwork":"blue"}""")
        val changed = source.awaitNowPlaying("state change") { it.title == "Second Song" }
        println("changed: $changed")
        assertEquals("Other Artist", changed.artist)
        assertEquals(PlaybackState.PAUSED, changed.state)
        assertEquals(0.0, changed.rate, 0.0)
        assertEquals("art-2", changed.artworkId)
        val art2 = source.artwork(200)!!
        assertEquals(200, pngWidth(art2))
        assertFalse(art2.contentEquals(art))

        // UPDATE_CONTENT_ITEM merges into the current item.
        ctl("""{"cmd":"update_item","title":"Merged Title"}""")
        val merged = source.awaitNowPlaying("item update") { it.title == "Merged Title" }
        assertEquals("Other Artist", merged.artist)
        assertEquals("Fake Album", merged.album)

        // Keep-alive and event channel reached the fake.
        Thread.sleep(2_500)
        val state = ctl("""{"cmd":"state"}""")
        println("fake state: $state")
        for (expected in listOf(
            "DEVICE_INFO_MESSAGE", "SET_CONNECTION_STATE_MESSAGE", "CLIENT_UPDATES_CONFIG_MESSAGE",
            "PLAYBACK_QUEUE_REQUEST_MESSAGE", "SEND_COMMAND_MESSAGE", "EVENT_REPLY", "POST /feedback", "RECORD ",
        )) {
            assertTrue("fake did not see $expected", state.contains(expected))
        }
        assertFalse(state.contains(""""feedback_count": 0,"""))

        // The receiver goes away: the source reports the loss.
        ctl("""{"cmd":"exit"}""")
        val lost = try {
            withTimeout(10_000) { source.connectionState.first { it is ConnectionState.Disconnected } }
        } catch (e: Exception) {
            throw AssertionError("no Disconnected after fake exit; state ${source.connectionState.value}", e)
        }
        println("after fake exit: $lost")
        assertNotNull((lost as ConnectionState.Disconnected).error)
        source.close()
        source.close()
        assertEquals(lost, source.connectionState.value)
    }
}
