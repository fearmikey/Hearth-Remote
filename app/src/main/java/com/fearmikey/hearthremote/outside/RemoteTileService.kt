package com.fearmikey.hearthremote.outside

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.fearmikey.hearthremote.MainActivity
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.appContainer

/**
 * Quick Settings tile "Hearth Remote": shows the last used TV and opens its remote. Unavailable
 * while no TV is paired. Refreshed every time the panel opens (not an active tile).
 */
class RemoteTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val store = appContainer.store
        val tv = primaryTv(store.devices.value, store.lastDeviceId.value)
        if (Build.VERSION.SDK_INT >= 29) {
            tile.label = getString(R.string.app_name)
            tile.subtitle = tv?.displayName ?: getString(R.string.tile_no_tv)
        } else {
            tile.label = tv?.displayName ?: getString(R.string.app_name)
        }
        tile.contentDescription = tv?.let { getString(R.string.tile_open_remote, it.displayName) } ?: getString(R.string.tile_no_tv)
        tile.state = if (tv != null) Tile.STATE_ACTIVE else Tile.STATE_UNAVAILABLE
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated") // pre-34 branch only
    override fun onClick() {
        super.onClick()
        val store = appContainer.store
        val tv = primaryTv(store.devices.value, store.lastDeviceId.value)
        val intent = tv?.let { LaunchIntents.openRemote(this, it.id) }
            ?: Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, REQ_TILE, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        } else {
            // The only variant before Android 14 (the PendingIntent one is API 34).
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private companion object {
        const val REQ_TILE = 200
    }
}
