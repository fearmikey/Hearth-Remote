package com.fearmikey.hearthremote.data

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * An Apple TV the user added (paired, or added by address and not paired yet).
 * [companionCredentials] / [airPlayCredentials] are serialized HapCredentials (pyatv format).
 */
data class SavedDevice(
    val id: String,
    /** Name the TV announces (or the address for manual entries). */
    val name: String,
    val host: String,
    val companionPort: Int? = null,
    val airPlayPort: Int? = null,
    val model: String? = null,
    val companionCredentials: String? = null,
    val airPlayCredentials: String? = null,
    /** Local rename; never sent to the TV. */
    val customName: String? = null,
    /** Added with "Add by address" (mDNS may never see it). */
    val manual: Boolean = false,
) {
    val displayName: String get() = customName?.takeIf { it.isNotBlank() } ?: name
    val paired: Boolean get() = companionCredentials != null
    val nowPlayingPaired: Boolean get() = airPlayCredentials != null
}

/**
 * One SharedPreferences string per device (`device:<id>`), fields URL-encoded and joined by `|`
 * with a version tag first. Malformed entries are skipped instead of crashing the app.
 */
object DeviceCodec {
    const val PREFIX = "device:"
    private const val VERSION = "v1"

    fun key(id: String) = PREFIX + id

    fun encode(d: SavedDevice): String = listOf(
        VERSION, d.id, d.name, d.host, d.companionPort?.toString(), d.airPlayPort?.toString(), d.model,
        d.companionCredentials, d.airPlayCredentials, d.customName, if (d.manual) "1" else "0",
    ).joinToString("|") { it?.let(::enc) ?: "" }

    fun decode(raw: String): SavedDevice? = runCatching {
        val p = raw.split("|").map { if (it.isEmpty()) null else dec(it) }
        if (p.size < 11 || p[0] != VERSION) return null
        val id = p[1] ?: return null
        val host = p[3] ?: return null
        SavedDevice(
            id = id,
            name = p[2] ?: host,
            host = host,
            companionPort = p[4]?.toIntOrNull()?.takeIf { it in 1..65535 },
            airPlayPort = p[5]?.toIntOrNull()?.takeIf { it in 1..65535 },
            model = p[6],
            companionCredentials = p[7],
            airPlayCredentials = p[8],
            customName = p[9],
            manual = p[10] == "1",
        )
    }.getOrNull()

    /** All devices among the preference values, sorted by display name. */
    fun decodeAll(values: Map<String, *>): List<SavedDevice> =
        values.entries
            .filter { it.key.startsWith(PREFIX) }
            .mapNotNull { (it.value as? String)?.let(::decode) }
            .sortedBy { it.displayName.lowercase() }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun dec(s: String) = URLDecoder.decode(s, "UTF-8")
}
