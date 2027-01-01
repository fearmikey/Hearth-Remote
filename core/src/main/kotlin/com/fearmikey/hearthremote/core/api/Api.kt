package com.fearmikey.hearthremote.core.api

import com.fearmikey.hearthremote.core.hap.HapCredentials
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable

// Public API of :core used by the Android app. Protocol code lives in companion/ (remote control,
// apps, power, keyboard, touch) and airplay/ + mrp/ (now playing, artwork). Keep these types stable:
// the app codes against them and its debug simulator implements them.

/** One Apple TV found on the network (or added by address). [id] is stable across IP changes. */
data class AppleTv(
    val id: String,
    val name: String,
    val host: String,
    val companionPort: Int? = null,
    val airPlayPort: Int? = null,
    /** Model identifier from TXT records, e.g. "AppleTV14,1". */
    val model: String? = null,
)

/** A single mDNS service instance, as Android's NsdManager resolves it. */
data class ServiceRecord(
    /** "_companion-link._tcp" or "_airplay._tcp" (no trailing dot or ".local"). */
    val type: String,
    val instanceName: String,
    val host: String,
    val port: Int,
    val txt: Map<String, String>,
)

sealed interface ConnectionState {
    data object Connecting : ConnectionState
    data object Connected : ConnectionState
    /** [error] null = closed on purpose. */
    data class Disconnected(val error: String? = null) : ConnectionState
}

/** PIN pairing with one protocol. [begin] makes the TV show a 4-digit PIN; [finish] submits it. */
interface PairingSession : Closeable {
    suspend fun begin()
    suspend fun finish(pin: String): HapCredentials
}

enum class RemoteKey {
    UP, DOWN, LEFT, RIGHT, SELECT, MENU, HOME, PLAY_PAUSE, VOLUME_UP, VOLUME_DOWN,
    CHANNEL_UP, CHANNEL_DOWN, GUIDE, SCREENSAVER, CONTROL_CENTER, SIRI,
}

enum class PressType { TAP, DOUBLE_TAP, HOLD }

enum class MediaCommand { PLAY, PAUSE, NEXT, PREVIOUS }

enum class PowerState { ON, OFF, UNKNOWN }

enum class TouchPhase { DOWN, MOVE, UP }

data class LaunchableApp(val bundleId: String, val name: String)

/** Text field focus on the TV (tvOS 15+). [text] is the field's current content when focused. */
data class KeyboardState(val focused: Boolean = false, val text: String? = null)

/** Remote control over the Companion link (port from _companion-link._tcp, usually 49153). */
interface RemoteControl : Closeable {
    val connectionState: StateFlow<ConnectionState>
    val power: StateFlow<PowerState>
    val keyboard: StateFlow<KeyboardState>

    /**
     * Whether the TV can change the volume (`_iMC` media control flags). False when its Volume
     * Control is set to infrared or HDMI-CEC is off: volume key presses are then ignored by the TV,
     * only the physical remote can change it. Null until the TV has said.
     */
    val volumeControl: StateFlow<Boolean?>

    /**
     * The TV's volume level, 0..1, when it reports one. Refreshed with GetVolume whenever an `_iMC`
     * event says volume control is available (the TV sends one after each volume change) and after a
     * volume key press. Null while unknown, when volume control isn't available, or when the TV
     * doesn't answer GetVolume (not every setup may), so the app can fall back silently.
     * With HDMI-CEC the Apple TV reports a fixed, made-up level (seen: 48 % whatever the TV's real
     * volume); [NowPlayingSource.volumeCapabilities] RELATIVE should say so up front (not yet
     * confirmed on a real TV), if the now-playing link is paired. Don't show this level as real
     * until it is known to be (see the app's volumeSliderAllowed).
     */
    val volumeLevel: StateFlow<Float?>

    /**
     * Asks the Apple TV to set the volume to [level] (0..1, clamped); the resulting level arrives in
     * [volumeLevel]. The app's slider doesn't use this: with HDMI-CEC the Apple TV can only step the
     * TV's volume, so SetVolume may be acknowledged while the TV doesn't follow. The slider sends
     * [RemoteKey.VOLUME_UP]/[RemoteKey.VOLUME_DOWN] presses instead.
     */
    suspend fun setVolume(level: Float)

    suspend fun press(key: RemoteKey, type: PressType = PressType.TAP)
    suspend fun media(command: MediaCommand)

    /** Touchpad event in a 1000 x 1000 virtual pad (0,0 top left). */
    /**
     * [eventTimeNanos]: when the touch happened, on the System.nanoTime() clock (on Android the same
     * clock as MotionEvent / SystemClock.uptimeMillis). The TV derives swipe speed from these
     * timestamps, so pass the real event time: stamping at send time bunches queued events together
     * and the TV sees wild flings. Null = now.
     */
    suspend fun touch(phase: TouchPhase, x: Int, y: Int, eventTimeNanos: Long? = null)

    suspend fun turnOn()
    suspend fun turnOff()

    suspend fun apps(): List<LaunchableApp>
    suspend fun launch(bundleId: String)

    suspend fun setText(text: String)
    suspend fun appendText(text: String)
    suspend fun clearText()
}

enum class PlaybackState { PLAYING, PAUSED, STOPPED, LOADING, UNKNOWN }

data class NowPlaying(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val appBundleId: String? = null,
    val appName: String? = null,
    val state: PlaybackState = PlaybackState.UNKNOWN,
    val durationSec: Double? = null,
    /** Position at [positionTimestampMs] (wall clock); extrapolate with [rate] while playing. */
    val positionSec: Double? = null,
    val positionTimestampMs: Long = 0,
    val rate: Double = 0.0,
    /** Changes whenever the item's artwork changes; null when there is none. */
    val artworkId: String? = null,
)

/**
 * How the Apple TV can change the volume of its current audio output, as it announces it over the
 * media-remote tunnel (MRP VolumeCapabilities: None/Relative/Absolute/Both).
 * [RELATIVE]: only steps (Volume −/+), typical for a TV controlled over HDMI-CEC; a reported level
 * is then not a real one. [ABSOLUTE]/[BOTH]: the output has a real level that can be set.
 */
enum class VolumeCapabilities { NONE, RELATIVE, ABSOLUTE, BOTH }

/** Now-playing info over the AirPlay 2 media-remote tunnel (port from _airplay._tcp, usually 7000). */
interface NowPlayingSource : Closeable {
    val connectionState: StateFlow<ConnectionState>
    val nowPlaying: StateFlow<NowPlaying?>

    /**
     * The volume capabilities the Apple TV announced for its current output (pushed after the
     * session starts and again when the output changes), or null while unknown (not sent yet, or
     * never). NONE also covers "volume control not available". The default is always null, for
     * sources that can't tell.
     */
    val volumeCapabilities: StateFlow<VolumeCapabilities?> get() = UnknownVolumeCapabilities

    /** Current item's artwork as encoded image bytes (JPEG/PNG), or null. */
    suspend fun artwork(widthPx: Int): ByteArray?
    suspend fun seek(positionSec: Double)
}

private val UnknownVolumeCapabilities: StateFlow<VolumeCapabilities?> = MutableStateFlow<VolumeCapabilities?>(null).asStateFlow()

/**
 * Factories the app calls. Each body is owned by one protocol package; see AGENTS.md.
 * [clientName] is shown on the TV (Settings > Remotes and Devices), e.g. "Hearth Remote (Pixel 9)".
 */
object HearthCore {
    /** Companion pairing: owned by companion/. */
    fun companionPairing(host: String, port: Int, clientName: String): PairingSession =
        com.fearmikey.hearthremote.core.companion.CompanionPairingSession(host, port, clientName)

    /** Companion remote session: owned by companion/. Suspends until pair-verify completes. */
    suspend fun connectRemote(host: String, port: Int, credentials: HapCredentials, clientName: String): RemoteControl =
        com.fearmikey.hearthremote.core.companion.CompanionRemoteControl.connect(host, port, credentials, clientName)

    /** AirPlay pairing: owned by airplay/. */
    fun airPlayPairing(host: String, port: Int, clientName: String): PairingSession =
        com.fearmikey.hearthremote.core.airplay.AirPlayPairing(host, port, clientName)

    /** Now-playing session: owned by airplay/ + mrp/. Suspends until the tunnel is up. */
    suspend fun connectNowPlaying(host: String, port: Int, credentials: HapCredentials, clientName: String): NowPlayingSource =
        com.fearmikey.hearthremote.core.mrp.MrpNowPlayingSource.connect(host, port, credentials, clientName)

    /** Turns resolved mDNS records into devices (merges companion + airplay of one box). Owned by discovery/. */
    fun mergeRecords(records: List<ServiceRecord>): List<AppleTv> =
        com.fearmikey.hearthremote.core.discovery.RecordMerger.merge(records)

    /**
     * Asks [host] directly for its Companion and AirPlay services (current ports and TXT records),
     * without multicast. Blocking, up to 1.5 s; empty when it doesn't answer.
     */
    fun queryServices(host: String): List<ServiceRecord> =
        com.fearmikey.hearthremote.core.discovery.UnicastDnsSd.query(host)
}
