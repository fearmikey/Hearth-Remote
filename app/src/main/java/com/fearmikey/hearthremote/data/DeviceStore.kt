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
                }
            }
        }
    }
}

/** Per-TV [VolumeMark] (live / static_announced / static_seen; absent = unknown); not a `device:` key. */
internal fun volumeMarkKey(id: String) = "volume_mark:$id"

internal fun encodeVolumeMark(mark: VolumeMark): String? = if (mark == VolumeMark.UNKNOWN) null else mark.name.lowercase()

internal fun decodeVolumeMark(value: String?): VolumeMark =
    VolumeMark.entries.firstOrNull { it != VolumeMark.UNKNOWN && it.name.lowercase() == value } ?: VolumeMark.UNKNOWN
