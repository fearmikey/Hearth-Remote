package com.fearmikey.hearthremote.core.companion

import com.fearmikey.hearthremote.core.api.MediaCommand
import com.fearmikey.hearthremote.core.api.PowerState
import com.fearmikey.hearthremote.core.api.PressType
import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.core.api.TouchPhase
import com.fearmikey.hearthremote.core.hap.TlvTag
import java.security.MessageDigest

/** HID button codes of the `_hidC` command. */
enum class HidCommand(val code: Int) {
    UP(1), DOWN(2), LEFT(3), RIGHT(4), MENU(5), SELECT(6), HOME(7), VOLUME_UP(8), VOLUME_DOWN(9),
    SIRI(10), SCREENSAVER(11), SLEEP(12), WAKE(13), PLAY_PAUSE(14), CHANNEL_INCREMENT(15),
    CHANNEL_DECREMENT(16), GUIDE(17), PAGE_UP(18), PAGE_DOWN(19),
}

/** Media control codes of the `_mcc` command. */
enum class MediaControlCommand(val code: Int) {
    PLAY(1), PAUSE(2), NEXT_TRACK(3), PREVIOUS_TRACK(4), GET_VOLUME(5), SET_VOLUME(6), SKIP_BY(7),
}

/** One HID button transition; wait [delayAfterMs] before the next step. */
data class HidStep(val command: HidCommand, val down: Boolean, val delayAfterMs: Long = 0)

/** Companion message type (`_t`). */
object MessageType {
    const val EVENT = 1
    const val REQUEST = 2
    const val RESPONSE = 3
}

/**
 * Pure builders for Companion OPACK messages. Keys and values follow what the iOS remote sends
 * (as observed and implemented by pyatv); key order is kept so golden bytes stay stable.
 */
object CompanionMessages {
    const val TOUCHPAD_SIZE = 1000
    const val HOLD_DELAY_MS = 1000L
    const val SERVICE_TYPE = "com.apple.tvremoteservices"

    /** Identity we report in _systemInfo. Same values pyatv uses for a phone. */
    const val CLIENT_MODEL = "iPhone10,6"

    fun request(identifier: String, content: Map<String, Any?>, xid: Long): Map<String, Any?> =
        linkedMapOf("_i" to identifier, "_t" to MessageType.REQUEST, "_c" to content, "_x" to xid)

    fun event(identifier: String, content: Map<String, Any?>, xid: Long): Map<String, Any?> =
        linkedMapOf("_i" to identifier, "_t" to MessageType.EVENT, "_c" to content, "_x" to xid)

    /** Pair-setup / pair-verify carrier: TLV8 bytes in `_pd` plus protocol hints. */
    fun pairSetup(tlv: ByteArray): Map<String, Any?> = linkedMapOf("_pd" to tlv, "_pwTy" to 1)

    fun pairVerify(tlv: ByteArray, first: Boolean): Map<String, Any?> =
        if (first) linkedMapOf("_pd" to tlv, "_auTy" to 4) else linkedMapOf("_pd" to tlv)

    /**
     * `_systemInfo`: tells the TV who we are. [rpId] must be non-null and stable or the TV stops
     * pushing TVSystemStatus (power) events; derive it with [stableRpId].
     */
    fun systemInfo(clientName: String, clientId: ByteArray, rpId: String, pubId: String): Map<String, Any?> = linkedMapOf(
        "_bf" to 0,
        "_cf" to 512,
        "_clFl" to 128,
        "_i" to rpId,
        "_idsID" to clientId,
        "_pubID" to pubId,
        "_sf" to 256,
        "_sv" to "170.18",
        "model" to CLIENT_MODEL,
        "name" to clientName,
    )

    /** 12 hex chars derived from our pairing id, stable per pairing. */
    fun stableRpId(clientId: ByteArray): String = sha256(clientId).copyOfRange(0, 6).joinToString("") { "%02x".format(it) }

    /** MAC-style public id derived from our pairing id (locally administered bit set). */
    fun stablePubId(clientId: ByteArray): String {
        val b = sha256(clientId + "pub".toByteArray()).copyOfRange(0, 6)
        b[0] = ((b[0].toInt() and 0xFC) or 0x02).toByte()
        return b.joinToString(":") { "%02X".format(it) }
    }

    fun sessionStart(localSid: Long): Map<String, Any?> = linkedMapOf("_srvT" to SERVICE_TYPE, "_sid" to localSid)

    fun sessionStop(sid: Long): Map<String, Any?> =
        linkedMapOf("_srvT" to SERVICE_TYPE, "_sid" to if (sid < 0) Opack.SizedInt(sid, 8) else sid)

    /** Combined session id: remote sid in the high 32 bits, ours in the low 32. */
    fun combinedSid(remoteSid: Long, localSid: Long): Long = (remoteSid shl 32) or (localSid and 0xFFFFFFFFL)

    fun tvRcSessionStart(): Map<String, Any?> = linkedMapOf("ProtocolVersionKey" to "1.2")

    fun registerEvents(events: List<String>): Map<String, Any?> = linkedMapOf("_regEvents" to events)

    fun deregisterEvents(events: List<String>): Map<String, Any?> = linkedMapOf("_deregEvents" to events)

    fun hid(command: HidCommand, down: Boolean): Map<String, Any?> =
        linkedMapOf("_hBtS" to if (down) 1 else 2, "_hidC" to command.code)

    fun mediaControl(command: MediaControlCommand): Map<String, Any?> = linkedMapOf("_mcc" to command.code)

    /** `_mcc` GetVolume; the response carries `_c._vol` (0.0..1.0). */
    fun getVolume(): Map<String, Any?> = mediaControl(MediaControlCommand.GET_VOLUME)

    /** `_mcc` SetVolume with `_vol` 0.0..1.0 (clamped; NaN counts as 0). */
    fun setVolume(level: Float): Map<String, Any?> =
        linkedMapOf("_mcc" to MediaControlCommand.SET_VOLUME.code, "_vol" to (if (level.isNaN()) 0.0 else level.coerceIn(0f, 1f).toDouble()))

    /** `_vol` from a GetVolume response's `_c`; null when missing, not a number or outside 0..1. */
    fun volumeLevel(content: Map<*, *>?): Float? {
        val v = (content?.get("_vol") as? Number)?.toDouble() ?: return null
        if (v.isNaN() || v < 0.0 || v > 1.0) return null
        return v.toFloat()
    }

    fun touchStart(): Map<String, Any?> =
        linkedMapOf("_height" to TOUCHPAD_SIZE.toDouble(), "_tFl" to 0, "_width" to TOUCHPAD_SIZE.toDouble())

    fun touchStop(): Map<String, Any?> = linkedMapOf("_i" to 1)

    /** `_hidT` touch event; [ns] is nanoseconds since _touchStart. */
    fun touchEvent(ns: Long, x: Int, y: Int, phase: TouchPhase): Map<String, Any?> = linkedMapOf(
        "_ns" to ns,
        "_tFg" to 1,
        "_cx" to clampTouch(x),
        "_tPh" to touchPhaseCode(phase),
        "_cy" to clampTouch(y),
    )

    fun launchApp(bundleIdOrUrl: String): Map<String, Any?> =
        linkedMapOf((if (isUrlOrScheme(bundleIdOrUrl)) "_urlS" else "_bundleID") to bundleIdOrUrl)

    fun textInput(tiD: ByteArray): Map<String, Any?> = linkedMapOf("_tiV" to 1, "_tiD" to tiD)

    /** Touch phase codes: 1 press, 3 hold/move, 4 release (5 = click, unused here). */
    fun touchPhaseCode(phase: TouchPhase): Int = when (phase) {
        TouchPhase.DOWN -> 1
        TouchPhase.MOVE -> 3
        TouchPhase.UP -> 4
    }

    fun clampTouch(v: Int): Int = v.coerceIn(0, TOUCHPAD_SIZE)

    /** Like Python's urlparse(...).scheme being non-empty: "https://x", "netflix:", but not "com.apple.TVMusic". */
    fun isUrlOrScheme(s: String): Boolean = Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(s)

    /** HID code for a remote key, or null when it can't be sent over Companion (Siri needs an audio stream). */
    fun hidFor(key: RemoteKey): HidCommand? = when (key) {
        RemoteKey.UP -> HidCommand.UP
        RemoteKey.DOWN -> HidCommand.DOWN
        RemoteKey.LEFT -> HidCommand.LEFT
        RemoteKey.RIGHT -> HidCommand.RIGHT
        RemoteKey.SELECT -> HidCommand.SELECT
        RemoteKey.MENU -> HidCommand.MENU
        RemoteKey.HOME -> HidCommand.HOME
        RemoteKey.PLAY_PAUSE -> HidCommand.PLAY_PAUSE
        RemoteKey.VOLUME_UP -> HidCommand.VOLUME_UP
        RemoteKey.VOLUME_DOWN -> HidCommand.VOLUME_DOWN
        RemoteKey.CHANNEL_UP -> HidCommand.CHANNEL_INCREMENT
        RemoteKey.CHANNEL_DOWN -> HidCommand.CHANNEL_DECREMENT
        RemoteKey.GUIDE -> HidCommand.GUIDE
        RemoteKey.SCREENSAVER -> HidCommand.SCREENSAVER
        // PageDown opens Control Center directly (tested on an Apple TV 4K 2nd gen); a Home hold also
        // works but tvOS reacts only after the 1 s hold plus its own delay.
        RemoteKey.CONTROL_CENTER -> HidCommand.PAGE_DOWN
        RemoteKey.SIRI -> null
    }

    /** Full press plan for a key; Control Center is always a single PageDown tap. Null = unsupported. */
    fun pressPlanFor(key: RemoteKey, type: PressType): List<HidStep>? {
        val command = hidFor(key) ?: return null
        return pressPlan(command, if (key == RemoteKey.CONTROL_CENTER) PressType.TAP else type)
    }

    /** Button transitions for a press: tap = down/up, double tap = two taps, hold = down, 1 s, up. */
    fun pressPlan(command: HidCommand, type: PressType): List<HidStep> = when (type) {
        PressType.TAP -> listOf(HidStep(command, true), HidStep(command, false))
        PressType.DOUBLE_TAP -> listOf(
            HidStep(command, true), HidStep(command, false), HidStep(command, true), HidStep(command, false),
        )
        PressType.HOLD -> listOf(HidStep(command, true, HOLD_DELAY_MS), HidStep(command, false))
    }

    fun mediaFor(command: MediaCommand): MediaControlCommand = when (command) {
        MediaCommand.PLAY -> MediaControlCommand.PLAY
        MediaCommand.PAUSE -> MediaControlCommand.PAUSE
        MediaCommand.NEXT -> MediaControlCommand.NEXT_TRACK
        MediaCommand.PREVIOUS -> MediaControlCommand.PREVIOUS_TRACK
    }

    /** SystemStatus `state`: 1 asleep, 2 screensaver, 3 awake, 4 idle. */
    fun powerFromSystemStatus(state: Long?): PowerState = when (state) {
        1L -> PowerState.OFF
        2L, 3L, 4L -> PowerState.ON
        else -> PowerState.UNKNOWN
    }

    /** `_mcF` bit set when the TV can change the volume (HDMI-CEC or AirPlay speakers). */
    const val MEDIA_CONTROL_VOLUME = 0x0100L

    /**
     * Volume control from an `_iMC` event's `_mcF` flags: true when the TV can change the volume
     * itself, false when it can't (volume set to infrared, or CEC off), null when `_mcF` is missing.
     */
    fun volumeFromMediaControlFlags(content: Map<*, *>?): Boolean? {
        val flags = (content?.get("_mcF") as? Number)?.toLong() ?: return null
        return flags and MEDIA_CONTROL_VOLUME != 0L
    }

    /** `_c` of FetchLaunchableApplicationsEvent maps bundle id to display name. */
    fun parseApps(content: Map<*, *>?): List<com.fearmikey.hearthremote.core.api.LaunchableApp> =
        content.orEmpty().mapNotNull { (k, v) ->
            val id = k as? String ?: return@mapNotNull null
            com.fearmikey.hearthremote.core.api.LaunchableApp(id, v as? String ?: id)
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    private fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
}

/** TLV entry Companion adds to the encrypted M5: OPACK {"name": clientName}, shown on the TV. */
fun companionNameTlv(clientName: String): Pair<Int, ByteArray> =
    TlvTag.NAME to Opack.encode(linkedMapOf("name" to clientName))
