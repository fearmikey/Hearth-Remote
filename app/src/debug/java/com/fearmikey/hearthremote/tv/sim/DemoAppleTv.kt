package com.fearmikey.hearthremote.tv.sim

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.fearmikey.hearthremote.core.api.ConnectionState
import com.fearmikey.hearthremote.core.api.KeyboardState
import com.fearmikey.hearthremote.core.api.LaunchableApp
import com.fearmikey.hearthremote.core.api.MediaCommand
import com.fearmikey.hearthremote.core.api.NowPlaying
import com.fearmikey.hearthremote.core.api.NowPlayingSource
import com.fearmikey.hearthremote.core.api.PairingSession
import com.fearmikey.hearthremote.core.api.PlaybackState
import com.fearmikey.hearthremote.core.api.PowerState
import com.fearmikey.hearthremote.core.api.PressType
import com.fearmikey.hearthremote.core.api.RemoteControl
import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.core.api.TouchPhase
import com.fearmikey.hearthremote.core.api.VolumeCapabilities
import com.fearmikey.hearthremote.core.hap.HapCredentials
import com.fearmikey.hearthremote.core.hap.PairingException
import com.fearmikey.hearthremote.tv.Simulators
import com.fearmikey.hearthremote.tv.TvBackend
import android.util.Log
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/**
 * In-process fake Apple TV for debug builds: PIN pairing (PIN [Simulators.PIN] for both steps),
 * a remote that logs every command, a playlist that plays on its own (position + rate, so the app
 * extrapolates progress like with a real TV), generated artwork, an app list, and keyboard focus
 * that turns on when the Search app is launched and off again with Back (MENU).
 */
class DemoAppleTv : TvBackend {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private data class Track(val title: String, val artist: String?, val album: String?, val app: String, val bundle: String, val duration: Double, val hue: Int)

    private val playlist = listOf(
        Track("Ember Nights", "The Hearthstones", "Slow Burn", "Music", "com.apple.TVMusic", 214.0, 18),
        Track("Mountain Timelapse", null, null, "TV", "com.apple.TVWatchList", 1260.0, 200),
        Track("Kindling", "Northern Lights Trio", "Firelight Sessions", "Music", "com.apple.TVMusic", 187.0, 32),
        Track("Ocean at Dusk", "Nature Sounds", null, "Podcasts", "com.apple.podcasts", 2712.0, 260),
    )
    private var index = 0

    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    private val _power = MutableStateFlow(PowerState.ON)
    private val _keyboard = MutableStateFlow(KeyboardState())
    private var ticker: Job? = null

    val apps = listOf(
        LaunchableApp("com.apple.TVWatchList", "TV"),
        LaunchableApp("com.apple.TVMusic", "Music"),
        LaunchableApp("com.apple.podcasts", "Podcasts"),
        LaunchableApp("com.apple.TVPhotos", "Photos"),
        LaunchableApp("com.apple.TVSearch", "Search"),
        LaunchableApp("com.apple.TVSettings", "Settings"),
        LaunchableApp("com.apple.Arcade", "Arcade"),
        LaunchableApp("com.example.campfire", "Campfire Stories"),
        LaunchableApp("com.example.weather", "Weather Window"),
        LaunchableApp("com.example.fireplace", "Cozy Fireplace 4K"),
        LaunchableApp("com.example.chess", "Living Room Chess"),
        LaunchableApp("com.example.yoga", "Morning Stretch"),
    )

    private fun log(msg: String) = Log.i("DemoAppleTv", msg)

    private fun startTrack(i: Int, playing: Boolean = true) {
        index = (i + playlist.size) % playlist.size
        val t = playlist[index]
        _nowPlaying.value = NowPlaying(
            title = t.title, artist = t.artist, album = t.album, appBundleId = t.bundle, appName = t.app,
            state = if (playing) PlaybackState.PLAYING else PlaybackState.PAUSED,
            durationSec = t.duration, positionSec = 0.0, positionTimestampMs = System.currentTimeMillis(),
            rate = if (playing) 1.0 else 0.0, artworkId = "demo-${t.hue}",
        )
    }

    private fun currentPosition(np: NowPlaying): Double {
        val base = np.positionSec ?: 0.0
        return if (np.state == PlaybackState.PLAYING) base + np.rate * (System.currentTimeMillis() - np.positionTimestampMs) / 1000.0 else base
    }

    private fun setPlaying(playing: Boolean) = _nowPlaying.update { np ->
        np ?: return@update null
        np.copy(
            state = if (playing) PlaybackState.PLAYING else PlaybackState.PAUSED,
            positionSec = currentPosition(np), positionTimestampMs = System.currentTimeMillis(),
            rate = if (playing) 1.0 else 0.0,
        )
    }

    private fun ensureTicker() {
        if (_nowPlaying.value == null) startTrack(0)
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                delay(1000)
                val np = _nowPlaying.value ?: continue
                if (np.state == PlaybackState.PLAYING && currentPosition(np) >= (np.durationSec ?: Double.MAX_VALUE)) startTrack(index + 1)
            }
        }
    }

    // --- Pairing ---

    private inner class DemoPairing(private val what: String) : PairingSession {
        private var begun = false
        override suspend fun begin() {
            delay(700)
            begun = true
            log("$what pairing: TV shows PIN ${Simulators.PIN}")
        }

        override suspend fun finish(pin: String): HapCredentials {
            check(begun) { "begin() first" }
            delay(600)
            if (pin.trim() != Simulators.PIN) throw PairingException("authentication failed (wrong PIN?)", 2)
            return HapCredentials(Random.nextBytes(32), Random.nextBytes(32), "DEMO-ATV".toByteArray(), Random.nextBytes(16))
        }

        override fun close() {}
    }

    override fun companionPairing(host: String, port: Int, clientName: String): PairingSession = DemoPairing("companion")
    override fun airPlayPairing(host: String, port: Int, clientName: String): PairingSession = DemoPairing("airplay")

    // --- Remote ---

    override suspend fun connectRemote(host: String, port: Int, credentials: HapCredentials, clientName: String): RemoteControl {
        delay(600)
        ensureTicker()
        return DemoRemote()
    }

    /** Demo TV volume (0..1); lives with the demo TV, so it survives reconnects. Volume keys step it by 5 %. */
    private val demoVolume = MutableStateFlow(0.3f)
    private val volumeStep = 0.05f

    private inner class DemoRemote : RemoteControl {
        private val state = MutableStateFlow<ConnectionState>(ConnectionState.Connected)
        override val connectionState: StateFlow<ConnectionState> = state.asStateFlow()
        override val power: StateFlow<PowerState> = _power.asStateFlow()
        override val keyboard: StateFlow<KeyboardState> = _keyboard.asStateFlow()
        override val volumeControl: StateFlow<Boolean?> = MutableStateFlow(true).asStateFlow()
        override val volumeLevel: StateFlow<Float?> = demoVolume.asStateFlow()

        override suspend fun setVolume(level: Float) {
            requireOpen()
            delay(80)
            demoVolume.value = level.coerceIn(0f, 1f)
            log("set volume ${"%.2f".format(java.util.Locale.US, demoVolume.value)}")
        }

        private fun requireOpen() {
            if (state.value != ConnectionState.Connected) throw java.io.IOException("not connected")
        }

        override suspend fun press(key: RemoteKey, type: PressType) {
            requireOpen()
            log("press $key $type")
            when (key) {
                RemoteKey.PLAY_PAUSE -> setPlaying(_nowPlaying.value?.state != PlaybackState.PLAYING)
                RemoteKey.MENU -> if (_keyboard.value.focused) _keyboard.value = KeyboardState()
                RemoteKey.HOME -> if (type == PressType.HOLD) log("home hold: app switcher")
                RemoteKey.VOLUME_UP -> demoVolume.value = (demoVolume.value + volumeStep).coerceAtMost(1f)
                RemoteKey.VOLUME_DOWN -> demoVolume.value = (demoVolume.value - volumeStep).coerceAtLeast(0f)
                else -> Unit
            }
        }

        override suspend fun media(command: MediaCommand) {
            requireOpen()
            log("media $command")
            when (command) {
                MediaCommand.PLAY -> setPlaying(true)
                MediaCommand.PAUSE -> setPlaying(false)
                MediaCommand.NEXT -> startTrack(index + 1)
                MediaCommand.PREVIOUS -> {
                    val np = _nowPlaying.value
                    if (np != null && currentPosition(np) > 3) startTrack(index) else startTrack(index - 1)
                }
            }
        }

        override suspend fun touch(phase: TouchPhase, x: Int, y: Int, eventTimeNanos: Long?) {
            requireOpen()
            if (phase != TouchPhase.MOVE) log("touch $phase $x,$y")
        }

        override suspend fun turnOn() { requireOpen(); delay(300); _power.value = PowerState.ON }
        override suspend fun turnOff() { requireOpen(); delay(300); _power.value = PowerState.OFF; setPlaying(false) }

        override suspend fun apps(): List<LaunchableApp> {
            requireOpen()
            delay(400)
            return apps
        }

        override suspend fun launch(bundleId: String) {
            requireOpen()
            log("launch $bundleId")
            if (bundleId == "com.apple.TVSearch") _keyboard.value = KeyboardState(focused = true, text = "")
        }

        override suspend fun setText(text: String) {
            requireOpen()
            if (!_keyboard.value.focused) throw IllegalStateException("no text field is focused")
            _keyboard.value = KeyboardState(true, text)
        }

        override suspend fun appendText(text: String) = setText((_keyboard.value.text ?: "") + text)
        override suspend fun clearText() = setText("")

        override fun close() {
            state.value = ConnectionState.Disconnected(null)
        }
    }

    // --- Now playing ---

    override suspend fun connectNowPlaying(host: String, port: Int, credentials: HapCredentials, clientName: String): NowPlayingSource {
        delay(500)
        ensureTicker()
        return DemoNowPlaying()
    }

    private inner class DemoNowPlaying : NowPlayingSource {
        private val state = MutableStateFlow<ConnectionState>(ConnectionState.Connected)
        override val connectionState: StateFlow<ConnectionState> = state.asStateFlow()
        override val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()
        /** The demo's level is real (it moves with −/+): absolute volume, so the slider shows at once. */
        override val volumeCapabilities: StateFlow<VolumeCapabilities?> = MutableStateFlow(VolumeCapabilities.BOTH)

        override suspend fun artwork(widthPx: Int): ByteArray? {
            val hue = playlist[index].hue
            val title = playlist[index].title
            return renderArtwork(widthPx.coerceIn(64, 1024), hue, title)
        }

        override suspend fun seek(positionSec: Double) {
            log("seek $positionSec")
            _nowPlaying.update { np ->
                np?.copy(positionSec = positionSec.coerceIn(0.0, np.durationSec ?: positionSec), positionTimestampMs = System.currentTimeMillis())
            }
        }

        override fun close() {
            state.value = ConnectionState.Disconnected(null)
        }
    }

    private fun renderArtwork(size: Int, hue: Int, title: String): ByteArray {
        val bmp = createBitmap(size, size)
        val c = Canvas(bmp)
        val a = android.graphics.Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.75f, 0.85f))
        val b = android.graphics.Color.HSVToColor(floatArrayOf((hue + 40f) % 360f, 0.85f, 0.35f))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), a, b, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p)
        p.shader = null
        p.color = android.graphics.Color.argb(70, 255, 255, 255)
        c.drawCircle(size * 0.72f, size * 0.3f, size * 0.22f, p)
        p.color = android.graphics.Color.WHITE
        p.textSize = size * 0.38f
        p.isFakeBoldText = true
        c.drawText(title.take(1), size * 0.1f, size * 0.85f, p)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }
}
