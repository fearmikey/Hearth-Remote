package com.fearmikey.hearthremote.data

import android.content.Context
import androidx.core.content.edit
import com.fearmikey.hearthremote.remote.VolumeMark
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
        prefs.edit { remove(DeviceCodec.key(id)); remove(volumeMarkKey(id)) }
        _devices.update { list -> list.filterNot { it.id == id } }
        setFavorites(id, emptyList())
    }

    /** What is known about this TV's reported volume level (decides whether the slider shows). */
    fun volumeMark(id: String): VolumeMark = decodeVolumeMark(prefs.getString(volumeMarkKey(id), null))

    fun setVolumeMark(id: String, mark: VolumeMark) {
        val value = encodeVolumeMark(mark)
        prefs.edit { if (value != null) putString(volumeMarkKey(id), value) else remove(volumeMarkKey(id)) }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit {
            SettingsCodec.encode(next).forEach { (k, v) ->
                when (v) {
                    is Boolean -> putBoolean(k, v)
                    is String -> putString(k, v)
                    is Int -> putInt(k, v)
                }
            }
        }
    }

    private val lastDeviceKey = "last_device_id"
    private val _lastDeviceId = MutableStateFlow(prefs.getString(lastDeviceKey, null))

    /**
     * The TV whose remote was opened last (Quick Settings tile, home-screen widget, shortcut
     * order). May point to a forgotten device: resolve it with [get].
     */
    val lastDeviceId: StateFlow<String?> = _lastDeviceId.asStateFlow()

    fun setLastDevice(id: String) {
        if (_lastDeviceId.value == id) return
        _lastDeviceId.value = id
        prefs.edit { putString(lastDeviceKey, id) }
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

/** Per-TV [VolumeMark] (live / static_announced / static_seen; absent = unknown); not a `device:` key. */
internal fun volumeMarkKey(id: String) = "volume_mark:$id"

internal fun encodeVolumeMark(mark: VolumeMark): String? = if (mark == VolumeMark.UNKNOWN) null else mark.name.lowercase()

internal fun decodeVolumeMark(value: String?): VolumeMark =
    VolumeMark.entries.firstOrNull { it != VolumeMark.UNKNOWN && it.name.lowercase() == value } ?: VolumeMark.UNKNOWN
