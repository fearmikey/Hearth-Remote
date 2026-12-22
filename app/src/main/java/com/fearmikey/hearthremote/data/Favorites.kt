package com.fearmikey.hearthremote.data

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * An app pinned to the remote screen of one TV. [name] is the display name cached at pin time, so the
 * favorites row renders before the TV's app list has loaded.
 */
data class FavoriteApp(val bundleId: String, val name: String)

/** Result of [Favorites.pin]. */
sealed interface PinResult {
    data class Pinned(val list: List<FavoriteApp>) : PinResult
    /** Already pinned: nothing changed. */
    data object AlreadyPinned : PinResult
    /** [Favorites.MAX] apps are pinned: the caller asks which one to replace. */
    data object Full : PinResult
}

/** Pure list rules for pinned apps: at most [MAX], ordered by pin time, no duplicates. */
object Favorites {
    const val MAX = 6

    fun pin(list: List<FavoriteApp>, app: FavoriteApp): PinResult = when {
        list.any { it.bundleId == app.bundleId } -> PinResult.AlreadyPinned
        list.size >= MAX -> PinResult.Full
        else -> PinResult.Pinned(list + app)
    }

    fun unpin(list: List<FavoriteApp>, bundleId: String): List<FavoriteApp> = list.filterNot { it.bundleId == bundleId }

    /** Unpins [oldBundleId] and pins [app] at the end (it's the newest pin). */
    fun replace(list: List<FavoriteApp>, oldBundleId: String, app: FavoriteApp): List<FavoriteApp> =
        (unpin(list, oldBundleId).filterNot { it.bundleId == app.bundleId } + app).take(MAX)

    /** Takes over the TV's current names (an app renamed in an update); order and ids stay. */
    fun refreshNames(list: List<FavoriteApp>, namesById: Map<String, String>): List<FavoriteApp> =
        list.map { f -> namesById[f.bundleId]?.takeIf { it.isNotBlank() && it != f.name }?.let { f.copy(name = it) } ?: f }
}

/**
 * One SharedPreferences string per device (`favorites:<deviceId>`): a version tag, then
 * `bundleId,name` pairs joined by `|`, each field URL-encoded. Malformed or duplicate entries are
 * skipped and the list is capped at [Favorites.MAX], so a hand-edited file never crashes the app.
 */
object FavoritesCodec {
    const val PREFIX = "favorites:"
    private const val VERSION = "v1"

    fun key(deviceId: String) = PREFIX + deviceId

    fun encode(list: List<FavoriteApp>): String =
        (listOf(VERSION) + list.take(Favorites.MAX).map { enc(it.bundleId) + "," + enc(it.name) }).joinToString("|")

    fun decode(raw: String?): List<FavoriteApp> {
        if (raw == null) return emptyList()
        val parts = raw.split("|")
        if (parts.firstOrNull() != VERSION) return emptyList()
        val out = ArrayList<FavoriteApp>()
        for (p in parts.drop(1)) {
            val fields = p.split(",")
            if (fields.size != 2) continue
            val id = runCatching { dec(fields[0]) }.getOrNull()?.trim().orEmpty()
            val name = runCatching { dec(fields[1]) }.getOrNull().orEmpty()
            if (id.isEmpty() || out.any { it.bundleId == id }) continue
            out += FavoriteApp(id, name.ifBlank { id })
            if (out.size == Favorites.MAX) break
        }
        return out
    }

    /** All non-empty favorite lists among the preference values, by device id. */
    fun decodeAll(values: Map<String, *>): Map<String, List<FavoriteApp>> =
        values.entries
            .filter { it.key.startsWith(PREFIX) && it.key.length > PREFIX.length }
            .mapNotNull { e -> decode(e.value as? String).takeIf { it.isNotEmpty() }?.let { e.key.removePrefix(PREFIX) to it } }
            .toMap()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun dec(s: String) = URLDecoder.decode(s, "UTF-8")
}
