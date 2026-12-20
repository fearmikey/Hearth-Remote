package com.fearmikey.hearthremote.core.mrp

import com.fearmikey.hearthremote.core.api.NowPlaying
import com.fearmikey.hearthremote.core.api.PlaybackState
import kotlin.math.abs

/**
 * Tracks what each MRP client (app) and player is doing, ported from pyatv's
 * pyatv/protocols/mrp/player_state.py: SET_STATE / UPDATE_CONTENT_ITEM update one player
 * (addressed by its PlayerPath); SET_NOW_PLAYING_CLIENT picks the active client and
 * SET_NOW_PLAYING_PLAYER the client's active player. What the UI shows is the active client's
 * active player (or its default player).
 */
class PlayerStateManager {

    class PlayerState(val identifier: String, var displayName: String?) {
        /** Raw PlaybackState.Enum, null until a SET_STATE carried one. */
        var rawPlaybackState: Int? = null
        var items: MutableList<ContentItemInfo> = mutableListOf()
        var location: Int = 0

        val isValid: Boolean get() = identifier.isNotEmpty()

        val metadata: ContentMetadata? get() = items.getOrNull(location)?.metadata
        val itemIdentifier: String? get() = items.getOrNull(location)?.identifier

        /** pyatv PlayerState.playback_state; null means idle. */
        val playbackState: Int?
            get() {
                val state = rawPlaybackState ?: return null
                if (state == Mrp.PLAYBACK_PAUSED) return if (metadata != null) Mrp.PLAYBACK_PAUSED else null
                if (state != Mrp.PLAYBACK_PLAYING) return state
                val rate = metadata?.playbackRate ?: return state
                if (isClose(rate.toDouble(), 0.0)) return Mrp.PLAYBACK_PLAYING
                if (isClose(rate.toDouble(), 1.0)) return Mrp.PLAYBACK_PLAYING
                return Mrp.PLAYBACK_SEEKING
            }

        fun handleSetState(s: SetStateInfo) {
            s.playbackState?.let { rawPlaybackState = it }
            s.playbackQueue?.let { q ->
                items = q.items.toMutableList()
                location = q.location
            }
        }

        fun handleContentItemUpdate(u: UpdateContentItemInfo) {
            for (updated in u.items) {
                for (existing in items) {
                    if (updated.identifier == existing.identifier) {
                        existing.metadata = existing.metadata.mergedWith(updated.metadata)
                    }
                }
            }
        }
    }

    class Client(val bundleIdentifier: String, var displayName: String?) {
        val players = LinkedHashMap<String, PlayerState>()
        var explicitActivePlayer: PlayerState? = null

        val activePlayer: PlayerState
            get() = explicitActivePlayer ?: players[DEFAULT_PLAYER_ID] ?: PlayerState("", null)

        fun player(p: NowPlayingPlayerInfo): PlayerState =
            players.getOrPut(p.identifier) { PlayerState(p.identifier, p.displayName) }
                .also { existing -> p.displayName?.let { existing.displayName = it } }
    }

    private val clients = LinkedHashMap<String, Client>()
    var activeClient: Client? = null
        private set

    private fun client(c: NowPlayingClientInfo): Client =
        clients.getOrPut(c.bundleIdentifier) { Client(c.bundleIdentifier, c.displayName) }
            .also { existing -> c.displayName?.let { existing.displayName = it } }

    private fun player(path: PlayerPathInfo): PlayerState = client(path.client).player(path.player)

    /** Player whose state is shown. */
    val playing: PlayerState get() = activeClient?.activePlayer ?: PlayerState("", null)

    /** Applies one incoming MRP message; returns true when it was a now-playing related message. */
    fun handle(message: MrpMessage): Boolean {
        when (message.type) {
            Mrp.SET_STATE -> {
                val s = SetStateInfo.from(message.inner(Mrp.EXT_SET_STATE) ?: return true)
                player(s.playerPath).handleSetState(s)
            }
            Mrp.UPDATE_CONTENT_ITEM -> {
                val u = UpdateContentItemInfo.from(message.inner(Mrp.EXT_UPDATE_CONTENT_ITEM) ?: return true)
                player(u.playerPath).handleContentItemUpdate(u)
            }
            Mrp.SET_NOW_PLAYING_CLIENT -> {
                val inner = message.inner(Mrp.EXT_SET_NOW_PLAYING_CLIENT)
                activeClient = client(NowPlayingClientInfo.from(inner?.message(1)))
            }
            Mrp.SET_NOW_PLAYING_PLAYER -> {
                val path = PlayerPathInfo.from(message.inner(Mrp.EXT_SET_NOW_PLAYING_PLAYER)?.message(1))
                val c = client(path.client)
                c.explicitActivePlayer = c.player(path.player)
            }
            Mrp.UPDATE_CLIENT -> {
                client(NowPlayingClientInfo.from(message.inner(Mrp.EXT_UPDATE_CLIENT)?.message(1)))
            }
            Mrp.REMOVE_CLIENT -> {
                val bundle = NowPlayingClientInfo.from(message.inner(Mrp.EXT_REMOVE_CLIENT)?.message(1)).bundleIdentifier
                val removed = clients.remove(bundle)
                if (removed != null && removed === activeClient) activeClient = null
            }
            Mrp.REMOVE_PLAYER -> {
                val path = PlayerPathInfo.from(message.inner(Mrp.EXT_REMOVE_PLAYER)?.message(1))
                val c = client(path.client)
                val p = c.players[path.player.identifier]
                if (p != null && p.isValid) {
                    c.players.remove(p.identifier)
                    if (c.explicitActivePlayer === p) c.explicitActivePlayer = null
                }
            }
            else -> return false
        }
        return true
    }

    /** pyatv MrpMetadata.artwork_id. */
    fun artworkId(): String? {
        val p = playing
        val md = p.metadata ?: return null
        if (!(md.artworkAvailable || md.hasArtworkUrl())) return null
        return md.artworkIdentifier ?: md.contentIdentifier ?: p.itemIdentifier
    }

    /** Snapshot for the UI, or null when nothing is known (no active app, no item). */
    fun snapshot(): NowPlaying? {
        val c = activeClient
        val p = playing
        val md = p.metadata
        if (c == null && md == null) return null
        val state = when (p.playbackState) {
            null -> PlaybackState.STOPPED // pyatv: Idle
            Mrp.PLAYBACK_PLAYING -> PlaybackState.PLAYING
            Mrp.PLAYBACK_PAUSED -> PlaybackState.PAUSED
            Mrp.PLAYBACK_STOPPED -> PlaybackState.STOPPED
            Mrp.PLAYBACK_INTERRUPTED -> PlaybackState.LOADING
            Mrp.PLAYBACK_SEEKING -> PlaybackState.PLAYING
            else -> PlaybackState.PAUSED // pyatv maps unknown values to Paused
        }
        val duration = md?.duration?.takeUnless { it.isNaN() }
        // pyatv build_playing_instance.position(): needs elapsedTimeTimestamp; extrapolate while
        // playing with a non-zero rate.
        val ts = md?.elapsedTimeTimestamp?.takeIf { it != 0.0 }
        val position = if (ts != null) (md.elapsedTime ?: 0.0) else null
        val rawRate = md?.playbackRate?.toDouble() ?: 0.0
        val rate = if (state == PlaybackState.PLAYING && position != null && !isClose(rawRate, 0.0)) rawRate else 0.0
        return NowPlaying(
            title = md?.title,
            artist = md?.trackArtistName,
            album = md?.albumName,
            appBundleId = c?.bundleIdentifier?.takeIf { it.isNotEmpty() },
            appName = c?.displayName,
            state = state,
            durationSec = duration,
            positionSec = position,
            positionTimestampMs = if (ts != null) cocoaToUnixMs(ts) else 0L,
            rate = rate,
            artworkId = artworkId(),
        )
    }

    companion object {
        const val DEFAULT_PLAYER_ID = "MediaRemote-DefaultPlayer"

        /** Seconds between 1970-01-01 and the Cocoa reference date 2001-01-01. */
        const val COCOA_EPOCH_OFFSET_SEC = 978307200.0

        fun cocoaToUnixMs(cocoaSeconds: Double): Long = ((cocoaSeconds + COCOA_EPOCH_OFFSET_SEC) * 1000.0).toLong()

        private fun isClose(a: Double, b: Double): Boolean = abs(a - b) <= 1e-9 * maxOf(abs(a), abs(b))
    }
}
