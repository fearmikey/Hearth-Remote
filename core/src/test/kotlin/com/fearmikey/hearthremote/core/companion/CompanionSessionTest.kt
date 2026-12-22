package com.fearmikey.hearthremote.core.companion

import com.fearmikey.hearthremote.core.api.ConnectionState
import com.fearmikey.hearthremote.core.api.PowerState
import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.core.api.TouchPhase
import com.fearmikey.hearthremote.core.crypto.hexToBytes
import com.fearmikey.hearthremote.core.hap.HapCredentials
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections

/**
 * Session logic against a scripted in-process peer speaking plain (unencrypted) frames:
 * request/response matching by `_x`, events, error replies and socket loss.
 */
class CompanionSessionTest {
    private val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
    private val received = Collections.synchronizedList(mutableListOf<Map<*, *>>())
    @Volatile private var peer: Socket? = null
    private val creds = HapCredentials(ByteArray(32), ByteArray(32), "TV".toByteArray(), "PHONE".toByteArray())

    private val tiD = KeyedArchiveTestData.FAKE_TI_D.hexToBytes()

    /** `_mcF` the peer reports in its _iMC events (256 = volume control available). */
    @Volatile private var mcF = 256

    /** The peer's volume (0..1); null = the peer answers GetVolume without `_vol`. */
    @Volatile private var peerVolume: Double? = 0.1

    private fun startPeer() = Thread {
        val s = server.accept()
        peer = s
        val out = s.getOutputStream()
        fun send(m: Map<String, Any?>) = synchronized(out) { out.write(CompanionFrames.encode(FrameType.E_OPACK, Opack.encode(m))); out.flush() }
        try {
            while (true) {
                val f = CompanionFrames.read(s.getInputStream()) ?: break
                val m = Opack.decode(f.payload) as Map<*, *>
                received.add(m)
                if (m["_t"] != 2L) continue
                val id = m["_i"] as String
                val content: Map<String, Any?> = when (id) {
                    "_sessionStart" -> mapOf("_sid" to 7)
                    "FetchAttentionState" -> mapOf("state" to 1)
                    "FetchLaunchableApplicationsEvent" -> mapOf("com.b" to "Bravo", "com.a" to "Alpha")
                    else -> emptyMap()
                }
                if (id == "_mcc") {
                    // Volume like pyatv's fake: GetVolume answers `_vol`; SetVolume stores it, pushes
                    // _iMC, then answers.
                    val c = m["_c"] as Map<*, *>
                    when (c["_mcc"]) {
                        5L -> send(linkedMapOf("_i" to id, "_x" to m["_x"], "_t" to 3, "_c" to (peerVolume?.let { mapOf("_vol" to it) } ?: emptyMap())))
                        6L -> {
                            peerVolume = (c["_vol"] as Number).toDouble()
                            send(linkedMapOf("_i" to "_iMC", "_x" to 1234, "_t" to 1, "_c" to mapOf("_mcF" to mcF)))
                            send(linkedMapOf("_i" to id, "_x" to m["_x"], "_t" to 3, "_c" to emptyMap<String, Any>()))
                        }
                        else -> send(linkedMapOf("_i" to id, "_x" to m["_x"], "_t" to 3, "_c" to emptyMap<String, Any>()))
                    }
                    continue
                }
                if (id == "_launchApp") {
                    send(linkedMapOf("_i" to id, "_x" to m["_x"], "_t" to 3, "_ec" to 1, "_em" to "No such app"))
                    continue
                }
                // Answer out of order with an unrelated event in between to exercise xid matching.
                send(linkedMapOf("_i" to "_iMC", "_x" to 1234, "_t" to 1, "_c" to mapOf("_mcF" to mcF)))
                send(linkedMapOf("_i" to id, "_x" to m["_x"], "_t" to 3, "_c" to content))
                if (id == "_hidC" && (m["_c"] as Map<*, *>)["_hidC"] == 2L && (m["_c"] as Map<*, *>)["_hBtS"] == 2L) {
                    send(linkedMapOf("_i" to "SystemStatus", "_x" to 1, "_t" to 1, "_c" to mapOf("state" to 3)))
                    send(linkedMapOf("_i" to "_tiStarted", "_x" to 2, "_t" to 1, "_c" to mapOf("_tiD" to tiD)))
                }
            }
        } catch (_: Exception) {
        } finally {
            s.close()
        }
    }.apply { isDaemon = true; start() }

    /** Snapshot of what the peer received (the peer thread keeps appending). */
    private fun rx() = synchronized(received) { received.toList() }

    @After fun tearDown() {
        server.close()
        peer?.close()
    }

    private suspend fun connect(): CompanionRemoteControl {
        startPeer()
        val conn = CompanionConnection.open("127.0.0.1", server.localPort)
        return CompanionRemoteControl.startSession(conn, creds, "Test Phone")
    }

    @Test fun sessionSetupEventsErrorsAndSocketLoss() = runBlocking {
        withTimeout(20_000) {
            val remote = connect()
            assertEquals(ConnectionState.Connected, remote.connectionState.value)
            assertEquals(PowerState.OFF, remote.power.value) // FetchAttentionState state 1
            assertEquals(false, remote.keyboard.value.focused) // _tiStart answered without _tiD
            assertEquals(true, remote.volumeControl.value) // _iMC with _mcF 256 arrived during setup

            val deadline = System.currentTimeMillis() + 3000
            // GetVolume (_mcc) requests run in parallel with the setup, so they're left out here.
            fun setupIds() = rx().map { it["_i"] }.filter { it != "_mcc" }
            while (setupIds().size < 9 && System.currentTimeMillis() < deadline) Thread.sleep(10)
            val ids = setupIds()
            assertEquals(
                listOf("_systemInfo", "_touchStart", "_sessionStart", "TVRCSessionStart", "_tiStart", "_interest",
                    "FetchAttentionState", "_interest", "_interest"),
                ids,
            )
            val sys = rx()[0]["_c"] as Map<*, *>
            assertEquals("Test Phone", sys["name"])
            assertEquals(CompanionMessages.stableRpId("PHONE".toByteArray()), sys["_i"])
            val regs = rx().filter { it["_i"] == "_interest" }.map { ((it["_c"] as Map<*, *>)["_regEvents"] as List<*>).single() }
            assertEquals(listOf("_iMC", "SystemStatus", "TVSystemStatus"), regs)

            // Releasing DOWN triggers a SystemStatus + _tiStarted push from the peer.
            remote.press(RemoteKey.DOWN)
            withTimeout(2000) { remote.power.first { it == PowerState.ON } }
            val kb = withTimeout(2000) { remote.keyboard.first { it.focused } }
            assertEquals("Fake Companion Keyboard Text", kb.text)

            assertEquals(listOf("Alpha", "Bravo"), remote.apps().map { it.name })
            try {
                remote.launch("com.missing")
                fail("error reply should throw")
            } catch (e: CompanionException) {
                assertTrue(e.message!!.contains("No such app"))
            }
            remote.touch(TouchPhase.DOWN, 10, 20)

            peer!!.close() // the TV goes away
            val state = withTimeout(3000) { remote.connectionState.first { it is ConnectionState.Disconnected } }
            assertTrue((state as ConnectionState.Disconnected).error != null)
            try {
                remote.press(RemoteKey.UP)
                fail("press after socket loss should fail")
            } catch (_: CompanionException) {
            }
            remote.close()
            assertEquals(state, remote.connectionState.value) // close() after loss keeps the error
        }
    }

    @Test fun volumeControlFollowsMediaControlFlags() = runBlocking {
        withTimeout(20_000) {
            mcF = 0x0003 // play + pause only: the TV's volume is on infrared
            val remote = connect()
            assertEquals(false, remote.volumeControl.value)
            mcF = 0x0103 // switched to CEC: the next _iMC turns volume on
            remote.press(RemoteKey.UP)
            withTimeout(2000) { remote.volumeControl.first { it == true } }
            remote.close()
        }
    }

    @Test fun volumeLevelFromGetVolumeAndSetVolume() = runBlocking {
        withTimeout(20_000) {
            val remote = connect()
            // The _iMC during setup has the volume bit: the session asks GetVolume.
            assertEquals(0.1f, withTimeout(3000) { remote.volumeLevel.first { it != null } }!!, 1e-6f)
            val gets = { rx().count { it["_i"] == "_mcc" && (it["_c"] as Map<*, *>)["_mcc"] == 5L } }

            remote.setVolume(0.42f)
            val set = rx().last { it["_i"] == "_mcc" && (it["_c"] as Map<*, *>)["_mcc"] == 6L }["_c"] as Map<*, *>
            assertEquals(0.42, set["_vol"] as Double, 1e-6)
            assertEquals(0.42f, withTimeout(3000) { remote.volumeLevel.first { it != null && it > 0.4f } }!!, 1e-6f)

            // A volume key press refreshes the level too (the peer changed it on its own here).
            peerVolume = 0.55
            val before = gets()
            remote.press(RemoteKey.VOLUME_UP)
            assertEquals(0.55f, withTimeout(3000) { remote.volumeLevel.first { it != null && it > 0.5f } }!!, 1e-6f)
            assertTrue(gets() > before)

            // Garbage / missing _vol: unknown, so the app shows no slider.
            peerVolume = null
            remote.press(RemoteKey.VOLUME_DOWN)
            withTimeout(3000) { remote.volumeLevel.first { it == null } }

            // Volume control goes away: level cleared without asking.
            peerVolume = 0.3
            remote.press(RemoteKey.UP)
            withTimeout(3000) { remote.volumeLevel.first { it != null } }
            mcF = 0x0003
            remote.press(RemoteKey.UP)
            withTimeout(3000) { remote.volumeLevel.first { it == null } }
            assertEquals(false, remote.volumeControl.value)
            remote.close()
        }
    }

    @Test fun noGetVolumeWithoutTheVolumeBit() = runBlocking {
        withTimeout(20_000) {
            mcF = 0x0003
            val remote = connect()
            remote.press(RemoteKey.VOLUME_UP)
            Thread.sleep(400)
            assertEquals(null, remote.volumeLevel.value)
            assertTrue(rx().none { it["_i"] == "_mcc" })
            remote.close()
        }
    }

    @Test fun closeIsIdempotentAndSaysGoodbye() = runBlocking {
        withTimeout(20_000) {
            val remote = connect()
            remote.close()
            remote.close()
            assertEquals(ConnectionState.Disconnected(null), remote.connectionState.value)
            val deadline = System.currentTimeMillis() + 3000
            while (rx().none { it["_i"] == "_sessionStop" } && System.currentTimeMillis() < deadline) Thread.sleep(20)
            val stop = rx().first { it["_i"] == "_sessionStop" }["_c"] as Map<*, *>
            assertEquals((7L shl 32), (stop["_sid"] as Long) and (0xFFFFFFFFL shl 32))
            assertTrue(rx().any { it["_i"] == "_touchStop" })
            assertTrue(rx().any { it["_i"] == "_interest" && (it["_c"] as Map<*, *>).containsKey("_deregEvents") })
        }
    }
}
