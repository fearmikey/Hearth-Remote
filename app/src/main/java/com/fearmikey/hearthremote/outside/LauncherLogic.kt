package com.fearmikey.hearthremote.outside

import com.fearmikey.hearthremote.data.SavedDevice

// Pure logic behind the Quick Settings tile, the home-screen widget and the launcher shortcuts
// (unit tested on the JVM).

/**
 * The TV the tile and the widget control: the one whose remote was opened last, else the first
 * paired TV (the list is sorted by name); null when nothing is paired.
 */
fun primaryTv(devices: List<SavedDevice>, lastId: String?): SavedDevice? =
    devices.firstOrNull { it.id == lastId && it.paired } ?: devices.firstOrNull { it.paired }

/** One dynamic launcher shortcut ("Wall Art" -> that TV's remote). */
data class ShortcutSpec(val id: String, val deviceId: String, val label: String)

fun shortcutId(deviceId: String) = "tv:$deviceId"

/** Up to [max] paired TVs, the last used first, then by name (the order of [devices]). */
fun shortcutSpecs(devices: List<SavedDevice>, lastId: String?, max: Int = MAX_SHORTCUTS): List<ShortcutSpec> {
    val paired = devices.filter { it.paired }
    val ordered = paired.filter { it.id == lastId } + paired.filter { it.id != lastId }
    return ordered.take(max.coerceAtLeast(0)).map { ShortcutSpec(shortcutId(it.id), it.id, it.displayName) }
}

const val MAX_SHORTCUTS = 4

/** Widget layout by width: the 2-cell size stacks the name above the buttons. */
enum class WidgetLayout { COMPACT, WIDE }

fun widgetLayoutFor(widthDp: Int): WidgetLayout = if (widthDp in 1 until WIDE_WIDGET_MIN_DP) WidgetLayout.COMPACT else WidgetLayout.WIDE

const val WIDE_WIDGET_MIN_DP = 180
