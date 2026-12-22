package com.fearmikey.hearthremote.core.companion

import com.fearmikey.hearthremote.core.api.ConnectionState
import com.fearmikey.hearthremote.core.api.HearthCore
import com.fearmikey.hearthremote.core.api.MediaCommand
import com.fearmikey.hearthremote.core.api.PowerState
import com.fearmikey.hearthremote.core.api.PressType
import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.core.api.TouchPhase
import com.fearmikey.hearthremote.core.hap.HapCredentials
import com.fearmikey.hearthremote.core.hap.PairingException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Opt-in end-to-end test against pyatv's fake Companion Apple TV.
 *
 * Start it with debug logs to a file and pass `host:port[,logfile]`:
 * ```
 * cd pyatv && env -u PYTHONPATH ../venv/bin/python scripts/fake_device.py --companion --local-ip 127.0.0.1 --debug > /tmp/fake.log
 * # port: grep "Started Companion server at port" /tmp/fake.log
 * HEARTH_FAKE_ATV=127.0.0.1:<port>,/tmp/fake.log ./gradlew :core:test --tests '*CompanionFakeDeviceE2ETest*'
 * ```
 * With a log file the test also asserts on what the fake device saw (buttons, power, launch, touch).
 */
class CompanionFakeDeviceE2ETest {
    private val spec = System.getenv("HEARTH_FAKE_ATV")?.takeIf { it.isNotBlank() }
    private val host get() = spec!!.substringBefore(',').substringBeforeLast(':')
    private val port get() = spec!!.substringBefore(',').substringAfterLast(':').toInt()
    private val log: File? get() = spec?.substringAfter(',', "")?.takeIf { it.isNotBlank() }?.let(::File)

    private val clientName = "Hearth Remote E2E"

    private suspend fun pair(pin: String): HapCredentials {
        val session = HearthCore.companionPairing(host, port, clientName)
        session.use {
            it.begin()
            return it.finish(pin)
        }
    }

    /** Waits until the fake device's debug log contains [needle] after [fromOffset]. */
    private suspend fun expectLog(needle: String, fromOffset: Long = 0) {
        val file = log ?: return
        val deadline = System.currentTimeMillis() + 3000
        while (System.currentTimeMillis() < deadline) {
            val text = file.readText()
            if (text.length > fromOffset && text.substring(fromOffset.toInt()).contains(needle)) return
            delay(50)
        }
        fail("fake device log has no \"$needle\"")
    }

    private fun logSize(): Long = log?.length() ?: 0

    @Test fun wrongPinIsRejected() = runBlocking {
        assumeTrue("set HEARTH_FAKE_ATV=host:port to run", spec != null)
        try {
            pair("0000")
            fail("pairing with a wrong PIN succeeded")
        } catch (e: PairingException) {
            assertEquals(2, e.tlvError)
        }
    }

    @Test fun pairConnectAndControl() = runBlocking {
        assumeTrue("set HEARTH_FAKE_ATV=host:port to run", spec != null)
        withTimeout(90_000) {
            val credentials = pair("1111")
            assertEquals("5D797FD3-3538-427E-A47B-A32FC6CF3A6A", String(credentials.deviceId)) // pyatv server_auth.SERVER_IDENTIFIER
            // Credentials survive the pyatv-compatible string form.
            val restored = HapCredentials.parse(credentials.serialize())

            val start = logSize()
            val remote = HearthCore.connectRemote(host, port, restored, clientName)
            try {
                assertEquals(ConnectionState.Connected, remote.connectionState.value)
                expectLog("'name': '$clientName'", start)
                expectLog("'_srvT': 'com.apple.tvremoteservices'", start)
                assertEquals(PowerState.ON, remote.power.value) // FetchAttentionState -> Awake
                assertTrue(remote.keyboard.value.focused)
                // "Fake Companion Keyboard Text" on a fresh fake; the fake keeps text across connections.
                assertTrue(remote.keyboard.value.text != null)

                // Every key except Siri, which needs audio.
                val names = mapOf(
                    RemoteKey.UP to "up", RemoteKey.DOWN to "down", RemoteKey.LEFT to "left", RemoteKey.RIGHT to "right",
                    RemoteKey.SELECT to "select", RemoteKey.MENU to "menu", RemoteKey.HOME to "home",
                    RemoteKey.PLAY_PAUSE to "play_pause", RemoteKey.VOLUME_UP to "volume_up",
                    RemoteKey.VOLUME_DOWN to "volume_down", RemoteKey.CHANNEL_UP to "channel_up",
                    RemoteKey.CHANNEL_DOWN to "channel_down", RemoteKey.GUIDE to "guide",
                    RemoteKey.SCREENSAVER to "screensaver", RemoteKey.CONTROL_CENTER to "control_center",
                )
                for ((key, name) in names) {
                    val at = logSize()
                    remote.press(key)
                    expectLog("Button pressed: $name", at)
                }
                for (type in listOf(PressType.DOUBLE_TAP, PressType.HOLD)) {
                    val at = logSize()
                    remote.press(RemoteKey.SELECT, type)
                    expectLog("Button pressed: select", at)
                }
                try {
                    remote.press(RemoteKey.SIRI)
                    fail("Siri should be unsupported")
                } catch (_: UnsupportedOperationException) {
                }

                for (cmd in MediaCommand.entries) {
                    val at = logSize()
                    remote.media(cmd)
                    expectLog("Activated Media Control Command", at)
                }

                assertEquals(emptyList<Any>(), remote.apps()) // the fake has no apps installed by default
                var at = logSize()
                remote.launch("com.example.hearth")
                expectLog("'_bundleID': 'com.example.hearth'", at)
                at = logSize()
                remote.launch("https://example.com/watch")
                expectLog("'_urlS': 'https://example.com/watch'", at)

                // Text: the fake keeps the field text, and _tiStart reports it back.
                remote.setText("hello")
                assertEquals("hello", remote.keyboard.value.text)
                remote.appendText(" world")
                assertEquals("hello world", remote.keyboard.value.text) // "hello" came back from the TV
                remote.clearText()
                assertEquals("", remote.keyboard.value.text)
                remote.appendText("abc")
                assertEquals("abc", remote.keyboard.value.text)

                // Swipe left to right across the pad.
                at = logSize()
                remote.touch(TouchPhase.DOWN, 100, 500)
                for (x in 200..800 step 100) {
                    remote.touch(TouchPhase.MOVE, x, 500)
                    delay(16)
                }
                remote.touch(TouchPhase.UP, 900, 500)
                // (The fake logs every phase as "move" since it compares an int to an Enum; check the payloads.)
                expectLog("'_cx': 100, '_tPh': 1, '_cy': 500}", at)
                expectLog("'_cx': 500, '_tPh': 3, '_cy': 500}", at)
                expectLog("'_cx': 900, '_tPh': 4, '_cy': 500}", at)
                expectLog("Touch event move to (900, 500)", at)

                at = logSize()
                remote.turnOff()
                expectLog("Putting device to sleep", at)
                assertEquals(PowerState.OFF, remote.power.value)
                at = logSize()
                remote.turnOn()
                expectLog("Waking up device", at)
                assertEquals(PowerState.ON, remote.power.value)
            } finally {
                remote.close()
            }
            assertEquals(ConnectionState.Disconnected(null), remote.connectionState.value)
            remote.close() // idempotent
            assertEquals(ConnectionState.Disconnected(null), remote.connectionState.value)
            try {
                remote.press(RemoteKey.UP)
                fail("press after close should fail")
            } catch (_: CompanionException) {
            }
            expectLog("Received OPACK: {'_i': '_sessionStop'", 0)
        }
    }

    /** pyatv's fake starts at volume 10 % and steps 5 % per key; SetVolume pushes _iMC before its reply. */
    @Test fun volumeLevelFollowsTheFake() = runBlocking {
        assumeTrue("set HEARTH_FAKE_ATV=host:port to run", spec != null)
        withTimeout(60_000) {
            val remote = HearthCore.connectRemote(host, port, pair("1111"), clientName)
            try {
                val initial = withTimeout(5000) { remote.volumeLevel.first { it != null } }!!
                remote.press(RemoteKey.VOLUME_UP)
                val up = withTimeout(5000) { remote.volumeLevel.first { it != null && it > initial + 0.01f } }!!
                assertEquals(initial + 0.05f, up, 0.001f)
                val offset = logSize()
                remote.setVolume(0.37f)
                assertEquals(0.37f, withTimeout(5000) { remote.volumeLevel.first { it != null && kotlin.math.abs(it - 0.37f) < 0.001f } }!!, 0.001f)
                expectLog("Volume changed to 37.0", offset)
            } finally {
                remote.close()
            }
        }
    }

    @Test fun badCredentialsFailToConnect() = runBlocking {
        assumeTrue("set HEARTH_FAKE_ATV=host:port to run", spec != null)
        val good = pair("1111")
        // Wrong device identity: pair-verify must reject the TV's signature.
        val wrong = good.copy(deviceId = "00000000-0000-0000-0000-000000000000".toByteArray())
        try {
            HearthCore.connectRemote(host, port, wrong, clientName).close()
            fail("connect with wrong credentials succeeded")
        } catch (_: PairingException) {
        }
    }
}
