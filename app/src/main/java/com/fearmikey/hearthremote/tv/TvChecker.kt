package com.fearmikey.hearthremote.tv

import com.fearmikey.hearthremote.core.api.HearthCore
import com.fearmikey.hearthremote.core.api.ServiceRecord
import com.fearmikey.hearthremote.data.SavedDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Result of asking a saved TV directly. [records] are the services it answered with (its current
 * ports), empty when only a port answered. [misses] counts failed checks in a row.
 */
data class TvCheck(val reachable: Boolean, val records: List<ServiceRecord> = emptyList(), val misses: Int = 0)

/**
 * Checks saved TVs at their last known address. Multicast discovery often misses a TV that is on,
 * so it alone can't tell that a TV is offline. The TV is asked for its services first, which also
 * gives its current ports; on networks that drop that query, an open port is enough.
 */
class TvChecker(
    private val query: (host: String) -> List<ServiceRecord> = HearthCore::queryServices,
    private val portOpen: (host: String, port: Int) -> Boolean = ::tcpPortOpen,
) {
    private val _checks = MutableStateFlow<Map<String, TvCheck>>(emptyMap())
    /** By saved device id; a TV that wasn't checked yet is absent. */
    val checks: StateFlow<Map<String, TvCheck>> = _checks.asStateFlow()

    suspend fun checkAll(devices: List<SavedDevice>) {
        val ids = devices.mapTo(HashSet()) { it.id }
        _checks.update { m -> m.filterKeys { it in ids } }
        coroutineScope { devices.forEach { launch { check(it) } } }
    }

    suspend fun check(device: SavedDevice) {
        if (Simulators.backendFor(device.host) != null) return
        val result = withContext(Dispatchers.IO) { probe(device) }
        _checks.update { it + (device.id to nextCheck(it[device.id], result)) }
    }

    private fun probe(device: SavedDevice): TvCheck {
        val records = query(device.host)
        if (records.isNotEmpty()) {
            // Another device may have taken over the address.
            val same = mergeRecordsSafely(records).any { device.manual || it.id == device.id || sameName(it, device) }
            return if (same) TvCheck(true, records) else TvCheck(false)
        }
        val open = portOpen(device.host, device.companionPort ?: DEFAULT_COMPANION_PORT) ||
            portOpen(device.host, device.airPlayPort ?: DEFAULT_AIRPLAY_PORT)
        return TvCheck(open)
    }
}

/** One lost check on Wi-Fi is not "offline": a TV that was reachable needs [MAX_MISSES] in a row. */
internal fun nextCheck(previous: TvCheck?, result: TvCheck): TvCheck {
    if (result.reachable) {
        return if (result.records.isEmpty() && previous != null) result.copy(records = previous.records) else result
    }
    val misses = (previous?.misses ?: 0) + 1
    return if (previous?.reachable == true && misses < MAX_MISSES) previous.copy(misses = misses) else TvCheck(false, misses = misses)
}

internal const val MAX_MISSES = 2
private const val PORT_TIMEOUT_MS = 1_500

private fun tcpPortOpen(host: String, port: Int): Boolean = try {
    Socket().use { it.connect(InetSocketAddress(host, port), PORT_TIMEOUT_MS) }
    true
} catch (_: IOException) {
    false
} catch (_: SecurityException) {
    false
}
