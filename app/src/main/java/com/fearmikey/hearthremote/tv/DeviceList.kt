package com.fearmikey.hearthremote.tv

import com.fearmikey.hearthremote.core.api.AppleTv
import com.fearmikey.hearthremote.core.api.HearthCore
import com.fearmikey.hearthremote.core.api.ServiceRecord
import com.fearmikey.hearthremote.data.SavedDevice

const val TYPE_COMPANION = "_companion-link._tcp"
const val TYPE_AIRPLAY = "_airplay._tcp"

/** One row on the home screen: a saved device, a discovered one, or both matched together. */
data class TvEntry(
    val id: String,
    val name: String,
    val host: String,
    val companionPort: Int?,
    val airPlayPort: Int?,
    val model: String?,
    /** The saved record (credentials, local name), null for a TV only seen on the network. */
    val saved: SavedDevice?,
    /** Seen by discovery right now. */
    val online: Boolean,
) {
    val paired: Boolean get() = saved?.paired == true
    val nowPlayingPaired: Boolean get() = saved?.nowPlayingPaired == true
    val manual: Boolean get() = saved?.manual == true
}

/**
 * Merges resolved mDNS records into devices with the core's merge; while the core has no
 * implementation (or it fails), uses [fallbackMerge] so discovery still lists something.
 */
fun mergeRecordsSafely(records: List<ServiceRecord>): List<AppleTv> =
    try {
        HearthCore.mergeRecords(records)
    } catch (t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException) throw t
        fallbackMerge(records)
    }

/**
 * Minimal record merge: Companion and AirPlay instances of one box share the instance name.
 * The id is the AirPlay `deviceid` (MAC-like, stable across IP changes) when known.
 */
fun fallbackMerge(records: List<ServiceRecord>): List<AppleTv> =
    records.groupBy { it.instanceName.trim().lowercase() }.values.map { group ->
        val companion = group.firstOrNull { it.type == TYPE_COMPANION }
        val airplay = group.firstOrNull { it.type == TYPE_AIRPLAY }
        val first = companion ?: airplay ?: group.first()
        val deviceId = airplay?.txt?.get("deviceid")?.uppercase()
        AppleTv(
            id = deviceId ?: "name:${first.instanceName}",
            name = first.instanceName,
            host = companion?.host ?: first.host,
            companionPort = companion?.port,
            airPlayPort = airplay?.port,
            model = airplay?.txt?.get("model") ?: companion?.txt?.get("rpMd"),
        )
    }

/**
 * Only boxes we can control: a Companion port is required (every remote feature uses it), and a
 * known model must be an Apple TV (HomePods, Macs and iPhones advertise the same services).
 */
fun isControllableAppleTv(tv: AppleTv): Boolean =
    tv.companionPort != null && (tv.model == null || tv.model!!.startsWith("AppleTV", ignoreCase = true))

/**
 * Home list: saved devices first matched to discovery by id, then by host (a manual entry gets
 * its real ports/name once mDNS sees it), followed by unpaired discovered TVs. Saved devices take
 * the discovered address so a DHCP change doesn't break the remote.
 */
fun buildDeviceList(saved: List<SavedDevice>, discovered: List<AppleTv>): List<TvEntry> {
    val tvs = discovered.filter(::isControllableAppleTv)
    val used = HashSet<String>()
    val savedEntries = saved.map { s ->
        val match = tvs.firstOrNull { it.id == s.id && it.id !in used }
            ?: tvs.firstOrNull { it.host == s.host && it.id !in used }
        if (match != null) used += match.id
        TvEntry(
            id = s.id,
            name = s.displayName,
            host = match?.host ?: s.host,
            companionPort = match?.companionPort ?: s.companionPort,
            airPlayPort = match?.airPlayPort ?: s.airPlayPort,
            model = match?.model ?: s.model,
            saved = s,
            online = match != null,
        )
    }
    val others = tvs.filter { it.id !in used }.sortedBy { it.name.lowercase() }.map { tv ->
        TvEntry(tv.id, tv.name, tv.host, tv.companionPort, tv.airPlayPort, tv.model, saved = null, online = true)
    }
    return savedEntries.sortedWith(compareByDescending<TvEntry> { it.paired }.thenBy { it.name.lowercase() }) + others
}

/** Friendly model name from the TXT model identifier; null when unknown (the raw id is shown instead). */
fun modelName(model: String?): String? = when (model?.substringBefore(',')) {
    null -> null
    "AppleTV5" -> "Apple TV HD"
    "AppleTV6" -> "Apple TV 4K"
    "AppleTV11" -> "Apple TV 4K (2nd generation)"
    "AppleTV14" -> "Apple TV 4K (3rd generation)"
    else -> null
}

/** Host as typed: trimmed, brackets stripped from IPv6 literals; null when obviously invalid. */
fun normalizeHost(input: String): String? {
    val h = input.trim().removePrefix("[").removeSuffix("]")
    if (h.isEmpty() || h.length > 253) return null
    if (h.any { it.isWhitespace() || it == '/' || it == '@' }) return null
    return h
}

/** Port field: blank = [default]; otherwise must be 1..65535, else null (invalid). */
fun parsePort(input: String, default: Int): Int? {
    val t = input.trim()
    if (t.isEmpty()) return default
    return t.toIntOrNull()?.takeIf { it in 1..65535 }
}
