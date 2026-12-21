package com.fearmikey.hearthremote

import android.app.Application
import android.os.Build
import com.fearmikey.hearthremote.data.DeviceStore
import com.fearmikey.hearthremote.outside.OutsideSurfaces
import com.fearmikey.hearthremote.remote.RemoteSessionManager
import com.fearmikey.hearthremote.tv.NsdDiscovery
import com.fearmikey.hearthremote.tv.Simulators
import com.fearmikey.hearthremote.tv.TvEntry
import com.fearmikey.hearthremote.tv.buildDeviceList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** Manual dependency container: one store, one discovery and the merged device list for the process. */
class AppContainer(private val app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store = DeviceStore(app)
    val discovery = NsdDiscovery(app)

    /** The remote session; outlives the activity while the notification service holds it. */
    val sessions = RemoteSessionManager(app, this)

    /** Launcher shortcuts and the home-screen widget follow the saved TVs. */
    val surfaces = OutsideSurfaces(app, store).also { it.start(CoroutineScope(SupervisorJob() + Dispatchers.Main)) }

    /** Home list: saved devices matched with what discovery sees, plus the debug demo TV. */
    val entries: StateFlow<List<TvEntry>> =
        combine(store.devices, discovery.devices, store.settings) { saved, found, s ->
            val demo = Simulators.demoDevice()?.takeIf { s.showDemoDevice }
            buildDeviceList(saved, found + listOfNotNull(demo))
        }.stateIn(appScope, SharingStarted.Eagerly, buildDeviceList(store.devices.value, emptyList()))

    /** The entry for [id] (saved or discovered); falls back to the saved record while the list catches up. */
    fun entry(id: String): TvEntry? = entries.value.firstOrNull { it.id == id }
        ?: store.get(id)?.let { s ->
            TvEntry(s.id, s.displayName, s.host, s.companionPort, s.airPlayPort, s.model, s, online = false)
        }

    /** Shown on the TV under Remotes and Devices, e.g. "Hearth Remote (Pixel 9)". */
    val clientName: String
        get() = app.getString(R.string.client_name, Build.MODEL ?: "Android")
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
