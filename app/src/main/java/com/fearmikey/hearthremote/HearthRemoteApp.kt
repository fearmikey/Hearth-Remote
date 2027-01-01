package com.fearmikey.hearthremote

import android.app.Application
import android.os.Build
import com.fearmikey.hearthremote.data.DeviceStore
import com.fearmikey.hearthremote.outside.OutsideSurfaces
import com.fearmikey.hearthremote.remote.RemoteSessionManager
import com.fearmikey.hearthremote.tv.NsdDiscovery
import com.fearmikey.hearthremote.tv.Simulators
import com.fearmikey.hearthremote.tv.TvEntry
import com.fearmikey.hearthremote.tv.TvChecker
import com.fearmikey.hearthremote.tv.buildDeviceList
import com.fearmikey.hearthremote.tv.combineRecords
import com.fearmikey.hearthremote.tv.learnedAddresses
import com.fearmikey.hearthremote.tv.mergeRecordsSafely
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Manual dependency container: one store, one discovery and the merged device list for the process. */
class AppContainer(private val app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store = DeviceStore(app)
    val discovery = NsdDiscovery(app)
    val checker = TvChecker()

    /** The remote session; outlives the activity while the notification service holds it. */
    val sessions = RemoteSessionManager(app, this)

    /** Launcher shortcuts and the home-screen widget follow the saved TVs. */
    val surfaces = OutsideSurfaces(app, store).also { it.start(CoroutineScope(SupervisorJob() + Dispatchers.Main)) }

    /** TVs on the network: multicast discovery plus the saved TVs' direct answers. */
    private val tvs = combine(discovery.found, checker.checks) { found, checks -> mergeRecordsSafely(combineRecords(found, checks)) }

    /** Home list: saved devices matched with what the network shows, plus the debug demo TV. */
    val entries: StateFlow<List<TvEntry>> =
        combine(store.devices, tvs, checker.checks, store.settings) { saved, found, checks, s ->
            val demo = Simulators.demoDevice()?.takeIf { s.showDemoDevice }
            buildDeviceList(saved, found + listOfNotNull(demo), checks)
        }.stateIn(appScope, SharingStarted.Eagerly, buildDeviceList(store.devices.value, emptyList()))

    init {
        // Main: the store's read-modify-write updates all happen there.
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            combine(store.devices, tvs, ::learnedAddresses).collect { changed ->
                changed.forEach { d ->
                    store.update(d.id) { it.copy(host = d.host, companionPort = d.companionPort, airPlayPort = d.airPlayPort) }
                }
            }
        }
    }

    /** Keeps discovery and the saved TVs' status current until cancelled (while the app is visible). */
    suspend fun watchNetwork() {
        discovery.start()
        try {
            while (true) {
                checker.checkAll(store.devices.value)
                delay(CHECK_INTERVAL_MS)
            }
        } finally {
            discovery.stop()
        }
    }

    /** Scans again and re-checks the saved TVs; returns when the checks are done. */
    suspend fun refresh() {
        discovery.restart()
        checker.checkAll(store.devices.value)
    }

    /** After a failed connect to [tried]: asks the TV again and returns its entry if the address or port changed. */
    suspend fun movedEntry(tried: TvEntry): TvEntry? {
        tried.saved?.let { checker.check(it) }
        return withTimeoutOrNull(MOVED_WAIT_MS) {
            entries.mapNotNull { list -> list.firstOrNull { it.id == tried.id } }
                .first { it.host != tried.host || it.companionPort != tried.companionPort }
        }
    }

    /** The entry for [id] (saved or discovered); falls back to the saved record while the list catches up. */
    fun entry(id: String): TvEntry? = entries.value.firstOrNull { it.id == id }
        ?: store.get(id)?.let { s ->
            TvEntry(s.id, s.displayName, s.host, s.companionPort, s.airPlayPort, s.model, s, online = false)
        }

    /** Shown on the TV under Remotes and Devices, e.g. "Hearth Remote (Pixel 9)". */
    val clientName: String
        get() = app.getString(R.string.client_name, Build.MODEL ?: "Android")

    private companion object {
        const val CHECK_INTERVAL_MS = 20_000L
        const val MOVED_WAIT_MS = 2_000L
    }
}

class HearthRemoteApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        registerActivityLifecycleCallbacks(container.sessions.activityCallbacks)
        // Debug builds: send the AirPlay/now-playing protocol trace to logcat (tag HearthNP) for field testing.
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            com.fearmikey.hearthremote.core.airplay.NowPlayingLog.sink = { android.util.Log.d("HearthNP", it) }
            com.fearmikey.hearthremote.core.companion.CompanionLog.sink = { android.util.Log.d("HearthRC", it) }
        }
    }
}

val android.content.Context.appContainer: AppContainer
    get() = (applicationContext as HearthRemoteApp).container
