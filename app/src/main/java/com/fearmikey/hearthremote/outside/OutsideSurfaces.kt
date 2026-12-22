package com.fearmikey.hearthremote.outside

import android.app.Application
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.data.DeviceStore
import com.fearmikey.hearthremote.data.SavedDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Keeps the launcher shortcuts and the home-screen widget in step with the saved TVs: updates them
 * whenever a TV is paired, renamed or forgotten, or another TV's remote is opened. The Quick
 * Settings tile reads the same state each time the panel opens.
 */
class OutsideSurfaces(private val app: Application, private val store: DeviceStore) {
    fun start(scope: CoroutineScope) {
        scope.launch {
            combine(store.devices, store.lastDeviceId) { devices, last ->
                // Only what the surfaces show: no churn on unrelated credential updates.
                devices.map { Triple(it.id, it.displayName, it.paired) } to primaryTv(devices, last)?.id
            }.distinctUntilChanged().collect {
                val devices = store.devices.value
                val last = store.lastDeviceId.value
                runCatching { publishShortcuts(devices, last) }
                    .onFailure { android.util.Log.w("HearthRemote", "shortcuts not updated", it) }
                runCatching { RemoteWidgetProvider.updateAll(app) }
            }
        }
    }

    private fun publishShortcuts(devices: List<SavedDevice>, last: String?) {
        val sm = app.getSystemService(ShortcutManager::class.java) ?: return
        val max = minOf(MAX_SHORTCUTS, sm.maxShortcutCountPerActivity)
        val all = shortcutSpecs(devices, last, Int.MAX_VALUE).mapIndexed { i, s ->
            ShortcutInfo.Builder(app, s.id)
                .setRank(i)
                .setShortLabel(s.label)
                .setLongLabel(s.label)
                .setIcon(Icon.createWithResource(app, R.drawable.ic_shortcut_tv))
                .setIntent(LaunchIntents.openRemote(app, s.deviceId))
                .build()
        }
        val infos = all.take(max)
        if (sm.dynamicShortcuts.map { it.id to it.shortLabel?.toString() } != infos.map { it.id to it.shortLabel?.toString() }) {
            sm.dynamicShortcuts = infos
        }
        // Pinned shortcuts of forgotten (or unpaired) TVs stop working instead of opening home.
        val pairedIds = devices.filter { it.paired }.map { shortcutId(it.id) }.toSet()
        val pinned = sm.pinnedShortcuts.map { it.id }
        val stale = pinned.filter { it !in pairedIds }
        if (stale.isNotEmpty()) sm.disableShortcuts(stale, app.getString(R.string.shortcut_disabled))
        val back = pinned.filter { it in pairedIds }
        // Lets the launcher rank the shortcuts by use (the remote of [last] was just opened).
        if (last != null && all.any { it.id == shortcutId(last) }) sm.reportShortcutUsed(shortcutId(last))
        if (back.isNotEmpty()) {
            sm.enableShortcuts(back)
            sm.updateShortcuts(all.filter { it.id in back }) // renamed TVs
        }
    }
}
