package com.fearmikey.hearthremote.core.discovery

import com.fearmikey.hearthremote.core.api.AppleTv
import com.fearmikey.hearthremote.core.api.ServiceRecord

/**
 * Turns resolved `_companion-link._tcp` and `_airplay._tcp` records into one [AppleTv] per box.
 *
 * Grouping: records of one box share a host address, and an Apple TV announces both services
 * under the same instance name; records are joined when either matches (so an IPv4 companion
 * record and an IPv6 AirPlay record of "Living Room" still merge).
 *
 * Stable id, first available: AirPlay `deviceid` (the box's MAC), companion `rpMRtID` (static on
 * tvOS 16+), companion `rpBA` (Bluetooth address), companion `rpHI`, else name@host. TXT keys are
 * matched case-insensitively (NsdManager keeps the announced case, pyatv lowercases them).
 *
 * Filtering: groups whose model (AirPlay `model`, companion `rpMd`) is known and isn't an Apple TV
 * (HomePod "AudioAccessory", Mac, iPhone, iPad, third-party AirPlay receivers) are dropped; groups
 * without a model are kept.
 */
object RecordMerger {
    const val COMPANION = "_companion-link._tcp"
    const val AIRPLAY = "_airplay._tcp"

    fun normalizeType(type: String): String =
        type.trim().trimEnd('.').removeSuffix(".local").trimEnd('.').lowercase()

    fun merge(records: List<ServiceRecord>): List<AppleTv> {
        val relevant = records.filter { normalizeType(it.type) == COMPANION || normalizeType(it.type) == AIRPLAY }
        if (relevant.isEmpty()) return emptyList()

        // Union-find over record indices, joined by host and by instance name.
        val parent = IntArray(relevant.size) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }
            return x
        }
        fun union(a: Int, b: Int) { parent[find(a)] = find(b) }
        val byHost = HashMap<String, Int>()
        val byName = HashMap<String, Int>()
        relevant.forEachIndexed { i, r ->
            byHost.putIfAbsent(normalizeHost(r.host), i)?.let { union(i, it) }
            byName.putIfAbsent(unescapeName(r.instanceName).lowercase(), i)?.let { union(i, it) }
        }

        val groups = relevant.indices.groupBy { find(it) }.values.map { idx -> idx.map { relevant[it] } }
        return groups.mapNotNull { toAppleTv(it) }
            .distinctBy { it.id }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    private fun toAppleTv(group: List<ServiceRecord>): AppleTv? {
        val companion = group.firstOrNull { normalizeType(it.type) == COMPANION }
        val airplay = group.firstOrNull { normalizeType(it.type) == AIRPLAY }
        val model = airplay?.txt("model")?.takeIf { it.isNotBlank() }
            ?: companion?.txt("rpMd")?.takeIf { it.isNotBlank() }
        if (model != null && !isAppleTvModel(model)) return null

        val name = unescapeName((companion ?: airplay!!).instanceName)
        val host = group.map { it.host }.sortedWith(compareBy({ isIpv6(it) }, { it })).first()
        val id = airplay?.txt("deviceid")?.takeIf { it.isNotBlank() }?.uppercase()
            ?: companion?.txt("rpMRtID")?.takeIf { it.isNotBlank() }?.uppercase()
            ?: companion?.txt("rpBA")?.takeIf { it.isNotBlank() }?.uppercase()
            ?: companion?.txt("rpHI")?.takeIf { it.isNotBlank() }?.lowercase()
            ?: "$name@$host"
        return AppleTv(
            id = id,
            name = name,
            host = host,
            companionPort = companion?.port,
            airPlayPort = airplay?.port,
            model = model,
        )
    }

    /** "AppleTV14,1" etc. Everything else with a model string is another kind of device. */
    fun isAppleTvModel(model: String): Boolean = model.trim().startsWith("AppleTV", ignoreCase = true)

    private fun ServiceRecord.txt(key: String): String? =
        txt[key] ?: txt.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

    private fun isIpv6(host: String) = host.contains(':')

    private fun normalizeHost(host: String): String = host.trim().removePrefix("/").substringBefore('%').lowercase()

    /** DNS-SD escapes like "Living\032Room" -> "Living Room". */
    fun unescapeName(name: String): String {
        if (!name.contains('\\')) return name
        val out = StringBuilder()
        var i = 0
        while (i < name.length) {
            val c = name[i]
            if (c == '\\' && i + 3 < name.length && name.substring(i + 1, i + 4).all(Char::isDigit)) {
                out.append(name.substring(i + 1, i + 4).toInt().toChar()); i += 4
            } else if (c == '\\' && i + 1 < name.length) {
                out.append(name[i + 1]); i += 2
            } else {
                out.append(c); i++
            }
        }
        return out.toString()
    }
}
