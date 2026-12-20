package com.fearmikey.hearthremote.core.nowplaying

import com.fearmikey.hearthremote.core.api.PlaybackState
import com.fearmikey.hearthremote.core.crypto.toHex
import com.fearmikey.hearthremote.core.mrp.Mrp
import com.fearmikey.hearthremote.core.mrp.MrpMessage
import com.fearmikey.hearthremote.core.mrp.PlaybackQueueInfo
import com.fearmikey.hearthremote.core.mrp.PlayerStateManager
import com.fearmikey.hearthremote.core.mrp.ProtoWriter
import com.fearmikey.hearthremote.core.mrp.SetStateInfo
import com.fearmikey.hearthremote.core.mrp.UpdateContentItemInfo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** MRP messages byte-for-byte against pyatv's protobuf classes, and player-state tracking. */
class MrpMessagesTest {
    @Test fun outgoingMessagesMatchPyatv() {
        assertEquals(
            Golden.str("pb_device_info"),
            Mrp.deviceInfo("Hearth Remote", "CLIENT-ID", "18G82", "REQ-1", "UID-1").toHex(),
        )
        assertEquals(Golden.str("pb_set_connection_state"), Mrp.setConnectionState("UID-1").toHex())
        assertEquals(Golden.str("pb_client_updates_config"), Mrp.clientUpdatesConfig("REQ-2", "UID-1").toHex())
        assertEquals(
            Golden.str("pb_playback_queue_request"),
            Mrp.playbackQueueRequest(0, 600.0, -1.0, "REQ-3", "UID-1").toHex(),
        )
        assertEquals(Golden.str("pb_seek"), Mrp.seekToPosition(42.5, "REQ-4", "UID-1").toHex())
    }

    @Test fun decodesSetState() {
        val msg = MrpMessage(Golden.hex("pb_set_state"))
        assertEquals(Mrp.SET_STATE, msg.type)
        assertNull(msg.identifier)
        val s = SetStateInfo.from(msg.inner(Mrp.EXT_SET_STATE)!!)
        assertEquals(Mrp.PLAYBACK_PLAYING, s.playbackState)
        assertEquals("Fake Player", s.displayName)
        assertEquals("com.example.music", s.playerPath.client.bundleIdentifier)
        assertEquals("Music", s.playerPath.client.displayName)
        assertEquals("MediaRemote-DefaultPlayer", s.playerPath.player.identifier)
        val q = s.playbackQueue!!
        assertEquals(0, q.location)
        val item = q.items.single()
        assertEquals("item-1", item.identifier)
        val md = item.metadata
        assertEquals("Song Ünïcode", md.title)
        assertEquals("Artist", md.trackArtistName)
        assertEquals("Album", md.albumName)
        assertEquals(245.5, md.duration!!, 0.0)
        assertEquals(12.25, md.elapsedTime!!, 0.0)
        assertEquals(1.0f, md.playbackRate!!, 0f)
        assertEquals(1797000000.0 - 978307200.0, md.elapsedTimeTimestamp!!, 0.0)
        assertEquals(true, md.artworkAvailable)
        assertEquals("image/png", md.artworkMimeType)
        assertEquals("art-1", md.artworkIdentifier)
        assertEquals("content-1", md.contentIdentifier)
        assertEquals(1, md.mediaType)
    }

    @Test fun decodesArtworkResponseAndCommandResult() {
        val msg = MrpMessage(Golden.hex("pb_artwork_response"))
        assertEquals("REQ-3", msg.identifier)
        val q = PlaybackQueueInfo.from(msg.inner(Mrp.EXT_SET_STATE)!!.message(3)!!)
        val item = q.items.single()
        assertArrayEquals(ByteArray(512) { it.toByte() }, item.artworkData)
        assertEquals(600, item.artworkDataWidth)
        assertEquals(600, item.artworkDataHeight)

        val res = MrpMessage(Golden.hex("pb_command_result"))
        assertEquals(Mrp.SEND_COMMAND_RESULT, res.type)
        assertEquals("REQ-4", res.identifier)
        assertEquals(0, res.inner(Mrp.EXT_SEND_COMMAND_RESULT)!!.int(1))
    }

    @Test fun decodesUpdateContentItem() {
        val msg = MrpMessage(Golden.hex("pb_update_content_item"))
        val u = UpdateContentItemInfo.from(msg.inner(Mrp.EXT_UPDATE_CONTENT_ITEM)!!)
        assertEquals("item-1", u.items.single().identifier)
        assertEquals(99.0, u.items.single().metadata.elapsedTime!!, 0.0)
        assertEquals("com.example.music", u.playerPath.client.bundleIdentifier)
    }

    @Test fun playerStateFromPyatvMessages() {
        val psm = PlayerStateManager()
        assertNull(psm.snapshot())
        psm.handle(MrpMessage(Golden.hex("pb_set_state")))
        // Not the active client yet, so nothing is shown (pyatv: playing = active client's player).
        assertNull(psm.snapshot())
        psm.handle(MrpMessage(Golden.hex("pb_set_now_playing_client")))
        val np = psm.snapshot()!!
        assertEquals("Song Ünïcode", np.title)
        assertEquals("Artist", np.artist)
        assertEquals("Album", np.album)
        assertEquals("com.example.music", np.appBundleId)
        assertEquals("Music", np.appName)
        assertEquals(PlaybackState.PLAYING, np.state)
        assertEquals(245.5, np.durationSec!!, 0.0)
        assertEquals(12.25, np.positionSec!!, 0.0)
        assertEquals(1797000000000L, np.positionTimestampMs)
        assertEquals(1.0, np.rate, 0.0)
        assertEquals("art-1", np.artworkId)

        // UPDATE_CONTENT_ITEM merges into the existing item (MergeFrom): position, rate, artwork id change.
        psm.handle(MrpMessage(Golden.hex("pb_update_content_item")))
        val np2 = psm.snapshot()!!
        assertEquals("Song Ünïcode", np2.title)
        assertEquals(99.0, np2.positionSec!!, 0.0)
        assertEquals(0.0, np2.rate, 0.0) // playing with rate 0: no extrapolation
        assertEquals(PlaybackState.PLAYING, np2.state)
        assertEquals("art-2", np2.artworkId)

        // A different player becomes active: it has no state, so nothing but the app is known.
        psm.handle(MrpMessage(Golden.hex("pb_set_now_playing_player")))
        val np3 = psm.snapshot()!!
        assertNull(np3.title)
        assertEquals(PlaybackState.STOPPED, np3.state)
        assertEquals("Music", np3.appName)
        assertNull(np3.artworkId)
    }

    private fun setState(bundle: String, player: String, state: Int?, title: String?, rate: Float? = null, location: Int = 0): MrpMessage {
        val inner = ProtoWriter()
        if (title != null) {
            inner.message(3) {
                int(1, location)
                repeat(location) { message(2) { string(1, "pad-$it") } }
                message(2) {
                    string(1, "id-$title")
                    message(2) {
                        string(1, title)
                        if (rate != null) float(39, rate)
                        double(74, 100.0)
                    }
                }
            }
        }
        if (state != null) inner.int(6, state)
        inner.message(9) {
            message(2) { string(2, bundle) }
            message(3) { string(1, player) }
        }
        return MrpMessage(Mrp.envelope(Mrp.SET_STATE, Mrp.EXT_SET_STATE, inner))
    }

    private fun nowPlayingClient(bundle: String, name: String? = null) = MrpMessage(
        Mrp.envelope(
            Mrp.SET_NOW_PLAYING_CLIENT, Mrp.EXT_SET_NOW_PLAYING_CLIENT,
            ProtoWriter().message(1) { string(2, bundle); if (name != null) string(7, name) },
        ),
    )

    @Test fun activeClientAndDefaultPlayerWin() {
        val psm = PlayerStateManager()
        psm.handle(setState("app.a", PlayerStateManager.DEFAULT_PLAYER_ID, Mrp.PLAYBACK_PLAYING, "A song"))
        psm.handle(setState("app.b", PlayerStateManager.DEFAULT_PLAYER_ID, Mrp.PLAYBACK_PAUSED, "B movie"))
        psm.handle(nowPlayingClient("app.a", "App A"))
        assertEquals("A song", psm.snapshot()!!.title)
        psm.handle(nowPlayingClient("app.b"))
        assertEquals("B movie", psm.snapshot()!!.title)
        assertEquals(PlaybackState.PAUSED, psm.snapshot()!!.state)
        // Updates to the inactive client are tracked but not shown.
        psm.handle(setState("app.a", PlayerStateManager.DEFAULT_PLAYER_ID, null, "A second song"))
        assertEquals("B movie", psm.snapshot()!!.title)
        psm.handle(nowPlayingClient("app.a"))
        assertEquals("A second song", psm.snapshot()!!.title)
        assertEquals("App A", psm.snapshot()!!.appName)
        assertEquals(PlaybackState.PLAYING, psm.snapshot()!!.state) // state kept from earlier SET_STATE
    }

    @Test fun playbackStateRules() {
        val psm = PlayerStateManager()
        psm.handle(nowPlayingClient("app"))
        // Paused without an item = idle (pyatv), shown as STOPPED
        psm.handle(setState("app", PlayerStateManager.DEFAULT_PLAYER_ID, Mrp.PLAYBACK_PAUSED, null))
        assertEquals(PlaybackState.STOPPED, psm.snapshot()!!.state)
        // Playing at 2x = seeking, shown as PLAYING with rate 2
        psm.handle(setState("app", PlayerStateManager.DEFAULT_PLAYER_ID, Mrp.PLAYBACK_PLAYING, "t", rate = 2.0f))
        assertEquals(PlaybackState.PLAYING, psm.snapshot()!!.state)
        assertEquals(2.0, psm.snapshot()!!.rate, 0.0)
        psm.handle(setState("app", PlayerStateManager.DEFAULT_PLAYER_ID, Mrp.PLAYBACK_INTERRUPTED, "t"))
        assertEquals(PlaybackState.LOADING, psm.snapshot()!!.state)
        assertEquals(0.0, psm.snapshot()!!.rate, 0.0)
        // Queue location selects the item
        psm.handle(setState("app", PlayerStateManager.DEFAULT_PLAYER_ID, Mrp.PLAYBACK_PLAYING, "third", location = 2))
        assertEquals("third", psm.snapshot()!!.title)
        // No artworkAvailable -> no artwork id
        assertNull(psm.snapshot()!!.artworkId)
    }

    @Test fun removeClientClearsActive() {
        val psm = PlayerStateManager()
        psm.handle(setState("app", PlayerStateManager.DEFAULT_PLAYER_ID, Mrp.PLAYBACK_PLAYING, "t"))
        psm.handle(nowPlayingClient("app"))
        assertEquals("t", psm.snapshot()!!.title)
        psm.handle(
            MrpMessage(
                Mrp.envelope(Mrp.REMOVE_CLIENT, Mrp.EXT_REMOVE_CLIENT, ProtoWriter().message(1) { string(2, "app") }),
            ),
        )
        assertNull(psm.snapshot())
    }
}
