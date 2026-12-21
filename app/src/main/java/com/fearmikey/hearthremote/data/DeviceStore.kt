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
}
