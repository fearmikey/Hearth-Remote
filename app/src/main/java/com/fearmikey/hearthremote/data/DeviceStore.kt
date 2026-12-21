package com.fearmikey.hearthremote.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Saved Apple TVs (with their pairing credentials) and app settings in app-private shared
 * preferences, excluded from backups (backup_rules / data_extraction_rules). Exposed as StateFlows;
 * writes use `apply()`.
 */
class DeviceStore(context: Context) {
    private val prefs = context.getSharedPreferences("hearth", Context.MODE_PRIVATE)

    private val _devices = MutableStateFlow(DeviceCodec.decodeAll(prefs.all))
    val devices: StateFlow<List<SavedDevice>> = _devices.asStateFlow()

    private val _settings = MutableStateFlow(SettingsCodec.decode(prefs.all))
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    fun get(id: String): SavedDevice? = _devices.value.firstOrNull { it.id == id }

    fun upsert(device: SavedDevice) {
        prefs.edit { putString(DeviceCodec.key(device.id), DeviceCodec.encode(device)) }
        _devices.update { list ->
            (list.filterNot { it.id == device.id } + device).sortedBy { it.displayName.lowercase() }
        }
    }

    fun update(id: String, transform: (SavedDevice) -> SavedDevice) {
        get(id)?.let { upsert(transform(it)) }
    }

    /** Removes the device and both credential sets. */
    fun forget(id: String) {
        prefs.edit { remove(DeviceCodec.key(id)) }
        _devices.update { list -> list.filterNot { it.id == id } }
        setFavorites(id, emptyList())
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit {
            SettingsCodec.encode(next).forEach { (k, v) ->
                when (v) {
                    is Boolean -> putBoolean(k, v)
                    is String -> putString(k, v)
                }
            }
        }
    }

    private val _favorites = MutableStateFlow(FavoritesCodec.decodeAll(prefs.all))
    /** Apps pinned to the remote screen, by device id (devices without pins are absent). */
    val favorites: StateFlow<Map<String, List<FavoriteApp>>> = _favorites.asStateFlow()

    fun favoritesOf(deviceId: String): List<FavoriteApp> = _favorites.value[deviceId].orEmpty()

    /** Replaces the pinned apps of [deviceId]; an empty list removes the key. */
    fun setFavorites(deviceId: String, list: List<FavoriteApp>) {
        val capped = list.take(Favorites.MAX)
        prefs.edit {
            if (capped.isEmpty()) remove(FavoritesCodec.key(deviceId)) else putString(FavoritesCodec.key(deviceId), FavoritesCodec.encode(capped))
        }
        _favorites.update { m -> if (capped.isEmpty()) m - deviceId else m + (deviceId to capped) }
    }
}
