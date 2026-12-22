package com.fearmikey.hearthremote.core.mrp

import com.fearmikey.hearthremote.core.api.VolumeCapabilities
import java.util.UUID

/**
 * The few MediaRemote (MRP) protobuf messages the now-playing feature needs, hand-encoded.
 * Field numbers come from pyatv's .proto files (pyatv/protocols/mrp/protobuf/): ProtocolMessage,
 * DeviceInfoMessage, SetConnectionStateMessage, ClientUpdatesConfigMessage, SetStateMessage,
 * PlaybackQueue, ContentItem, ContentItemMetadata, PlayerPath, NowPlayingClient, NowPlayingPlayer,
 * SetNowPlayingClient/PlayerMessage, UpdateContentItemMessage, UpdateClientMessage,
 * RemoveClient/PlayerMessage, PlaybackQueueRequestMessage, SendCommandMessage, CommandOptions,
 * SendCommandResultMessage, VolumeControlAvailabilityMessage, VolumeControlCapabilitiesDidChangeMessage.
 * Message contents mirror pyatv/protocols/mrp/messages.py.
 */
object Mrp {
    // ProtocolMessage.Type
    const val SEND_COMMAND = 1
    const val SEND_COMMAND_RESULT = 2
    const val SET_STATE = 4
    const val DEVICE_INFO = 15
    const val CLIENT_UPDATES_CONFIG = 16
    const val VOLUME_CONTROL_AVAILABILITY = 17
    const val PLAYBACK_QUEUE_REQUEST = 32
    const val SET_CONNECTION_STATE = 38
    const val SET_NOW_PLAYING_CLIENT = 46
    const val SET_NOW_PLAYING_PLAYER = 47
    const val REMOVE_CLIENT = 53
    const val REMOVE_PLAYER = 54
    const val UPDATE_CLIENT = 55
    const val UPDATE_CONTENT_ITEM = 56
    const val VOLUME_CONTROL_CAPABILITIES_DID_CHANGE = 64

    // ProtocolMessage fields
    const val F_TYPE = 1
    const val F_IDENTIFIER = 2
    const val F_ERROR_CODE = 4
    const val F_UNIQUE_IDENTIFIER = 85

    // Extension field number of the inner message, per message type.
    const val EXT_SEND_COMMAND = 6
    const val EXT_SEND_COMMAND_RESULT = 7
    const val EXT_SET_STATE = 9
    const val EXT_DEVICE_INFO = 20
    const val EXT_CLIENT_UPDATES_CONFIG = 21
    const val EXT_VOLUME_CONTROL_AVAILABILITY = 22
    const val EXT_PLAYBACK_QUEUE_REQUEST = 37
    const val EXT_SET_CONNECTION_STATE = 42
    const val EXT_SET_NOW_PLAYING_CLIENT = 50
    const val EXT_SET_NOW_PLAYING_PLAYER = 51
    const val EXT_REMOVE_CLIENT = 57
    const val EXT_REMOVE_PLAYER = 58
    const val EXT_UPDATE_CLIENT = 59
    const val EXT_UPDATE_CONTENT_ITEM = 60
    const val EXT_VOLUME_CONTROL_CAPABILITIES_DID_CHANGE = 68

    /** Command enum value from CommandInfo.proto. */
    const val COMMAND_SEEK_TO_PLAYBACK_POSITION = 45

    // PlaybackState.Enum (Common.proto)
    const val PLAYBACK_UNKNOWN = 0
    const val PLAYBACK_PLAYING = 1
    const val PLAYBACK_PAUSED = 2
    const val PLAYBACK_STOPPED = 3
    const val PLAYBACK_INTERRUPTED = 4
    const val PLAYBACK_SEEKING = 5

    fun newId(): String = UUID.randomUUID().toString().uppercase()

    /**
     * ProtocolMessage envelope as pyatv's messages.create() builds it: type, optional identifier,
     * errorCode 0 and a uniqueIdentifier, then the inner message as an extension field.
     * Serialization order (regular fields by number, then the extension) matches protobuf's.
     */
    fun envelope(
        type: Int,
        extField: Int?,
        inner: ProtoWriter?,
        identifier: String? = null,
        uniqueIdentifier: String = newId(),
    ): ByteArray {
        val w = ProtoWriter()
            .int(F_TYPE, type)
        if (identifier != null) w.string(F_IDENTIFIER, identifier)
        w.int(F_ERROR_CODE, 0)
        w.string(F_UNIQUE_IDENTIFIER, uniqueIdentifier)
        if (extField != null && inner != null) w.message(extField, inner)
        return w.toByteArray()
    }

    /** DEVICE_INFO_MESSAGE, the first message on a fresh MRP connection (messages.device_information). */
    fun deviceInfo(
        name: String,
        uniqueIdentifier: String,
        systemBuildVersion: String,
        identifier: String,
        envelopeUid: String = newId(),
    ): ByteArray {
        val info = ProtoWriter()
            .string(1, uniqueIdentifier)
            .string(2, name)
            .string(3, "iPhone") // localizedModelName
            .string(4, systemBuildVersion)
            .string(5, "com.apple.TVRemote") // applicationBundleIdentifier
            .string(6, "344.28") // applicationBundleVersion
            .int(7, 1) // protocolVersion
            .int(8, 108) // lastSupportedMessageType
            .bool(9, true) // supportsSystemPairing
            .bool(10, true) // allowsPairing
            .string(12, "com.apple.TVMusic") // systemMediaApplication
            .bool(13, true) // supportsACL
            .bool(14, true) // supportsSharedQueue
            .bool(15, true) // supportsExtendedMotion
            .int(17, 2) // sharedQueueVersion
            .int(21, 1) // deviceClass = iPhone
            .int(22, 1) // logicalDeviceCount
        return envelope(DEVICE_INFO, EXT_DEVICE_INFO, info, identifier, envelopeUid)
    }

    /** SET_CONNECTION_STATE_MESSAGE with state Connected (2). Sent without identifier, no reply. */
    fun setConnectionState(envelopeUid: String = newId()): ByteArray =
        envelope(SET_CONNECTION_STATE, EXT_SET_CONNECTION_STATE, ProtoWriter().int(1, 2), null, envelopeUid)

    /** CLIENT_UPDATES_CONFIG_MESSAGE with pyatv's defaults (artwork, volume, keyboard, output devices). */
    fun clientUpdatesConfig(identifier: String, envelopeUid: String = newId()): ByteArray {
        val c = ProtoWriter()
            .bool(1, true) // artworkUpdates
            .bool(2, false) // nowPlayingUpdates
            .bool(3, true) // volumeUpdates
            .bool(4, true) // keyboardUpdates
            .bool(5, true) // outputDeviceUpdates
        return envelope(CLIENT_UPDATES_CONFIG, EXT_CLIENT_UPDATES_CONFIG, c, identifier, envelopeUid)
    }

    /** PLAYBACK_QUEUE_REQUEST_MESSAGE asking for the item at [location] with artwork (messages.playback_queue_request). */
    fun playbackQueueRequest(
        location: Int,
        width: Double,
        height: Double,
        identifier: String,
        envelopeUid: String = newId(),
    ): ByteArray {
        val r = ProtoWriter()
            .int(1, location)
            .int(2, 1) // length
            .double(4, width)
            .double(5, height)
            .bool(13, true) // returnContentItemAssetsInUserCompletion
        return envelope(PLAYBACK_QUEUE_REQUEST, EXT_PLAYBACK_QUEUE_REQUEST, r, identifier, envelopeUid)
    }

    /** SEND_COMMAND_MESSAGE SeekToPlaybackPosition (messages.seek_to_position). */
    fun seekToPosition(positionSec: Double, identifier: String, envelopeUid: String = newId()): ByteArray {
        val c = ProtoWriter()
            .int(1, COMMAND_SEEK_TO_PLAYBACK_POSITION)
            .message(2) { double(9, positionSec) } // CommandOptions.playbackPosition
        return envelope(SEND_COMMAND, EXT_SEND_COMMAND, c, identifier, envelopeUid)
    }
}

/** A decoded ProtocolMessage envelope. */
class MrpMessage(val raw: ByteArray) {
    private val msg = ProtoMessage.parse(raw)
    val type: Int = msg.int(Mrp.F_TYPE) ?: 0
    val identifier: String? = msg.string(Mrp.F_IDENTIFIER)?.takeIf { it.isNotEmpty() }
    val errorCode: Int = msg.int(Mrp.F_ERROR_CODE) ?: 0

    /** The inner message at extension field [field], or null. */
    fun inner(field: Int): ProtoMessage? = msg.message(field)

    override fun toString(): String = "MrpMessage(type=$type, identifier=$identifier, ${raw.size} bytes)"
}

data class NowPlayingClientInfo(val bundleIdentifier: String, val displayName: String?) {
    companion object {
        /** NowPlayingClient: bundleIdentifier = 2, displayName = 7. A missing bundle id is "" like protobuf's default. */
        fun from(m: ProtoMessage?): NowPlayingClientInfo =
            NowPlayingClientInfo(m?.string(2) ?: "", m?.string(7)?.takeIf { it.isNotEmpty() })
    }
}

data class NowPlayingPlayerInfo(val identifier: String, val displayName: String?) {
    companion object {
        /** NowPlayingPlayer: identifier = 1, displayName = 2. */
        fun from(m: ProtoMessage?): NowPlayingPlayerInfo =
            NowPlayingPlayerInfo(m?.string(1) ?: "", m?.string(2)?.takeIf { it.isNotEmpty() })
    }
}

/** PlayerPath: origin = 1 (unused), client = 2, player = 3. */
data class PlayerPathInfo(val client: NowPlayingClientInfo, val player: NowPlayingPlayerInfo) {
    companion object {
        fun from(m: ProtoMessage?): PlayerPathInfo =
            PlayerPathInfo(NowPlayingClientInfo.from(m?.message(2)), NowPlayingPlayerInfo.from(m?.message(3)))
    }
}

/**
 * ContentItemMetadata, kept as raw bytes so pyatv's `MergeFrom` (used for UPDATE_CONTENT_ITEM) is
 * exact: protobuf merge == concatenating the serialized messages.
 */
class ContentMetadata(val raw: ByteArray) {
    private val m = ProtoMessage.parse(raw)
    val title: String? get() = m.string(1)
    val albumName: String? get() = m.string(6)
    val trackArtistName: String? get() = m.string(7)
    val duration: Double? get() = m.double(14)
    val artworkAvailable: Boolean get() = m.bool(19) ?: false
    val artworkMimeType: String? get() = m.string(31)
    val elapsedTime: Double? get() = m.double(35)
    val playbackRate: Float? get() = m.float(39)
    val contentIdentifier: String? get() = m.string(44)
    val mediaType: Int? get() = m.int(64)
    val artworkUrl: String? get() = m.string(70)
    /** Seconds since 2001-01-01 (Cocoa reference date) at which [elapsedTime] was valid. */
    val elapsedTimeTimestamp: Double? get() = m.double(74)
    val artworkIdentifier: String? get() = m.string(80)

    fun hasArtworkUrl(): Boolean = m.has(70)

    fun mergedWith(update: ContentMetadata): ContentMetadata = ContentMetadata(raw + update.raw)
}

/** ContentItem: identifier = 1, metadata = 2, artworkData = 3, artworkDataWidth = 13, artworkDataHeight = 14. */
class ContentItemInfo(
    val identifier: String?,
    var metadata: ContentMetadata,
    val artworkData: ByteArray?,
    val artworkDataWidth: Int?,
    val artworkDataHeight: Int?,
) {
    companion object {
        fun from(m: ProtoMessage): ContentItemInfo = ContentItemInfo(
            m.string(1),
            ContentMetadata(m.rawMessage(2) ?: ByteArray(0)),
            m.bytes(3),
            m.int(13),
            m.int(14),
        )
    }
}

/** PlaybackQueue: location = 1, contentItems = 2. */
class PlaybackQueueInfo(val location: Int, val items: List<ContentItemInfo>) {
    companion object {
        fun from(m: ProtoMessage): PlaybackQueueInfo =
            PlaybackQueueInfo(m.int(1) ?: 0, m.messages(2).map { ContentItemInfo.from(it) })
    }
}

/** SetStateMessage: playbackQueue = 3, displayName = 5, playbackState = 6, playerPath = 9. */
class SetStateInfo(
    val playbackState: Int?,
    val playbackQueue: PlaybackQueueInfo?,
    val displayName: String?,
    val playerPath: PlayerPathInfo,
) {
    companion object {
        fun from(m: ProtoMessage): SetStateInfo = SetStateInfo(
            m.int(6),
            m.message(3)?.let { PlaybackQueueInfo.from(it) },
            m.string(5),
            PlayerPathInfo.from(m.message(9)),
        )
    }
}

/** UpdateContentItemMessage: contentItems = 1, playerPath = 2. */
class UpdateContentItemInfo(val items: List<ContentItemInfo>, val playerPath: PlayerPathInfo) {
    companion object {
        fun from(m: ProtoMessage): UpdateContentItemInfo =
            UpdateContentItemInfo(m.messages(1).map { ContentItemInfo.from(it) }, PlayerPathInfo.from(m.message(2)))
    }
}

/**
 * The TV's own output-device id from its DEVICE_INFO reply: clusterID (35) or else deviceUID (19),
 * like pyatv's MrpAudio.device_uid. Volume messages for other output devices carry other ids.
 */
fun deviceUidFromDeviceInfo(m: ProtoMessage?): String? =
    m?.string(35)?.takeIf { it.isNotEmpty() } ?: m?.string(19)?.takeIf { it.isNotEmpty() }

/**
 * VolumeControlAvailabilityMessage: volumeControlAvailable = 1, volumeCapabilities = 2
 * (VolumeCapabilities.Enum None/Relative/Absolute/Both = 0..3; proto2 default None).
 * Unavailable volume control counts as NONE, like pyatv's MrpAudio treats it. An unknown enum value
 * gives null (don't guess).
 */
fun volumeCapabilitiesFrom(m: ProtoMessage?): VolumeCapabilities? {
    if (m == null) return null
    if (m.bool(1) == false) return VolumeCapabilities.NONE
    return when (m.int(2) ?: 0) {
        0 -> VolumeCapabilities.NONE
        1 -> VolumeCapabilities.RELATIVE
        2 -> VolumeCapabilities.ABSOLUTE
        3 -> VolumeCapabilities.BOTH
        else -> null
    }
}

/**
 * Volume capabilities carried by [msg], or null when it isn't a volume-capabilities message, or is
 * one for another output device. VOLUME_CONTROL_AVAILABILITY (17) applies to the TV itself;
 * VOLUME_CONTROL_CAPABILITIES_DID_CHANGE (64: capabilities = 1, outputDeviceUID = 4) is only taken
 * when its outputDeviceUID is the TV's [deviceUid] (pyatv's check), or when either id is unknown.
 */
fun volumeCapabilitiesFrom(msg: MrpMessage, deviceUid: String?): VolumeCapabilities? = when (msg.type) {
    Mrp.VOLUME_CONTROL_AVAILABILITY -> volumeCapabilitiesFrom(msg.inner(Mrp.EXT_VOLUME_CONTROL_AVAILABILITY))
    Mrp.VOLUME_CONTROL_CAPABILITIES_DID_CHANGE -> {
        val inner = msg.inner(Mrp.EXT_VOLUME_CONTROL_CAPABILITIES_DID_CHANGE)
        val output = inner?.string(4)?.takeIf { it.isNotEmpty() }
        if (output != null && deviceUid != null && output != deviceUid) null else volumeCapabilitiesFrom(inner?.message(1))
    }
    else -> null
}
