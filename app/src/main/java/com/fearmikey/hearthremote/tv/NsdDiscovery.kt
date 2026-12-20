package com.fearmikey.hearthremote.tv

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import com.fearmikey.hearthremote.core.api.AppleTv
import com.fearmikey.hearthremote.core.api.ServiceRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * mDNS discovery of `_companion-link._tcp` and `_airplay._tcp` with Android's NsdManager. Resolved
 * instances become [ServiceRecord]s, merged into [AppleTv]s by [mergeRecordsSafely]. Started while
 * the home screen is visible; [devices] keeps the last result between runs, minus lost services.
 */
class NsdDiscovery(context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val executor = Executors.newSingleThreadExecutor()

    private val records = LinkedHashMap<String, ServiceRecord>() // key: type + instance name
    private val _devices = MutableStateFlow<List<AppleTv>>(emptyList())
    val devices: StateFlow<List<AppleTv>> = _devices.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /** Last start failure (e.g. local network permission missing); null while fine. */
    private val _error = MutableStateFlow<Int?>(null)
    val error: StateFlow<Int?> = _error.asStateFlow()

    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val infoCallbacks = mutableListOf<Any>()

    // API < 34 can resolve one service at a time: queue them.
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    @Synchronized
    fun start() {
        if (nsd == null || listeners.isNotEmpty()) return
        _error.value = null
        for (type in listOf(TYPE_COMPANION, TYPE_AIRPLAY)) {
            val l = listener(type)
            try {
                nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l)
                listeners += l
            } catch (e: RuntimeException) {
                Log.w(TAG, "discoverServices($type) failed", e)
                _error.value = -1
            }
        }
        _running.value = listeners.isNotEmpty()
    }

    @Synchronized
    fun stop() {
        listeners.forEach { runCatching { nsd?.stopServiceDiscovery(it) } }
        listeners.clear()
        if (Build.VERSION.SDK_INT >= 34) infoCallbacks.forEach { unregisterInfo(it) }
        infoCallbacks.clear()
        resolveQueue.clear()
        _running.value = false
    }

    /** Clears the list and starts over (pull to refresh / Scan). */
    fun restart() {
        stop()
        synchronized(this) { records.clear() }
        publish()
        start()
    }

    private fun listener(type: String) = object : NsdManager.DiscoveryListener {
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.w(TAG, "start $serviceType failed: $errorCode")
            _error.value = errorCode
            synchronized(this@NsdDiscovery) { listeners.remove(this) }
            _running.value = synchronized(this@NsdDiscovery) { listeners.isNotEmpty() }
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        override fun onDiscoveryStarted(serviceType: String) {}
        override fun onDiscoveryStopped(serviceType: String) {}

        override fun onServiceFound(info: NsdServiceInfo) {
            resolve(info)
        }

        override fun onServiceLost(info: NsdServiceInfo) {
            synchronized(this@NsdDiscovery) { records.remove(type + "/" + info.serviceName) }
            publish()
        }
    }

    private fun resolve(info: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= 34) {
            registerInfo(info)
        } else {
            synchronized(this) { resolveQueue.addLast(info) }
            resolveNext()
        }
    }

    @RequiresApi(34)
    private fun registerInfo(info: NsdServiceInfo) {
        val cb = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {}
            override fun onServiceUpdated(si: NsdServiceInfo) {
                val host = pickAddress(si.hostAddresses) ?: return
                add(si, host)
            }
            override fun onServiceLost() {}
            override fun onServiceInfoCallbackUnregistered() {}
        }
        try {
            nsd?.registerServiceInfoCallback(info, executor, cb)
            synchronized(this) { infoCallbacks += cb }
        } catch (e: RuntimeException) {
            Log.w(TAG, "registerServiceInfoCallback failed", e)
        }
    }

    @RequiresApi(34)
    private fun unregisterInfo(cb: Any) {
        runCatching { nsd?.unregisterServiceInfoCallback(cb as NsdManager.ServiceInfoCallback) }
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        val next = synchronized(this) {
            if (resolving) return
            resolveQueue.removeFirstOrNull()?.also { resolving = true } ?: return
        }
        val done = {
            synchronized(this) { resolving = false }
            resolveNext()
        }
        try {
            nsd?.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(si: NsdServiceInfo, errorCode: Int) { done() }
                override fun onServiceResolved(si: NsdServiceInfo) {
                    si.host?.let { add(si, it) }
                    done()
                }
            }) ?: done()
        } catch (e: RuntimeException) {
            Log.w(TAG, "resolveService failed", e)
            done()
        }
    }

    private fun add(si: NsdServiceInfo, address: InetAddress) {
        val type = normalizeType(si.serviceType) ?: return
        val txt = si.attributes.orEmpty().mapValues { (_, v) -> v?.toString(Charsets.UTF_8) ?: "" }
        val host = address.hostAddress?.substringBefore('%') ?: return
        val rec = ServiceRecord(type, si.serviceName, host, si.port, txt)
        synchronized(this) { records[type + "/" + si.serviceName] = rec }
        publish()
    }

    private fun publish() {
        val snapshot = synchronized(this) { records.values.toList() }
        _devices.value = mergeRecordsSafely(snapshot)
    }

    private companion object {
        const val TAG = "NsdDiscovery"

        /** IPv4 first (simplest to connect to on home networks), else the first address. */
        fun pickAddress(list: List<InetAddress>): InetAddress? =
            list.firstOrNull { it is Inet4Address } ?: list.firstOrNull()
    }
}

/** NsdManager reports types like "._companion-link._tcp" or "_airplay._tcp.local."; normalize them. */
fun normalizeType(raw: String?): String? {
    val t = raw?.trim('.')?.removeSuffix(".local")?.trim('.') ?: return null
    return when {
        t.endsWith(TYPE_COMPANION) -> TYPE_COMPANION
        t.endsWith(TYPE_AIRPLAY) -> TYPE_AIRPLAY
        else -> null
    }
}
