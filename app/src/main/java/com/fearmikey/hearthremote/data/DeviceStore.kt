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
        prefs.edit { remove(DeviceCodec.key(id)); remove(volumeStaticKey(id)) }
        _devices.update { list -> list.filterNot { it.id == id } }
    }

    /** True when this TV's reported volume level was seen not to move (HDMI-CEC): no slider. */
    fun isVolumeStatic(id: String): Boolean = prefs.getBoolean(volumeStaticKey(id), false)

    fun setVolumeStatic(id: String, static: Boolean) {
        prefs.edit { if (static) putBoolean(volumeStaticKey(id), true) else remove(volumeStaticKey(id)) }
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
}

/** Per-TV mark that its reported volume level doesn't move (see VolumeStaticDetector); not a `device:` key. */
internal fun volumeStaticKey(id: String) = "volume_static:$id"
