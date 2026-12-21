package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.data.SavedDevice
import com.fearmikey.hearthremote.outside.ShortcutSpec
import com.fearmikey.hearthremote.outside.WidgetLayout
import com.fearmikey.hearthremote.outside.primaryTv
import com.fearmikey.hearthremote.outside.shortcutId
import com.fearmikey.hearthremote.outside.shortcutSpecs
import com.fearmikey.hearthremote.outside.widgetLayoutFor
import com.fearmikey.hearthremote.ui.BackStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LauncherLogicTest {
    private fun tv(id: String, name: String, paired: Boolean = true, custom: String? = null) =
        SavedDevice(id, name, "10.0.0.$id", companionCredentials = if (paired) "creds" else null, customName = custom)

    // DeviceStore keeps devices sorted by display name.
    private val den = tv("1", "Den")
    private val kitchen = tv("2", "Kitchen", paired = false)
    private val office = tv("3", "Office")
    private val wall = tv("4", "AppleTV", custom = "Wall Art")
    private val yard = tv("5", "Yard")
    private val zoo = tv("6", "Zoo")
    private val all = listOf(den, kitchen, office, wall, yard, zoo)

    @Test
    fun primaryTvIsTheLastUsedPairedOne() {
        assertEquals(wall, primaryTv(all, "4"))
        // Last used was forgotten or unpaired: first paired TV by name.
        assertEquals(den, primaryTv(all, "gone"))
        assertEquals(den, primaryTv(all, "2"))
        assertEquals(den, primaryTv(all, null))
        assertNull(primaryTv(listOf(kitchen), "2"))
        assertNull(primaryTv(emptyList(), null))
    }

    @Test
    fun shortcutsAreUpToFourPairedTvsLastUsedFirst() {
        assertEquals(
            listOf(
                ShortcutSpec("tv:4", "4", "Wall Art"),
                ShortcutSpec("tv:1", "1", "Den"),
                ShortcutSpec("tv:3", "3", "Office"),
                ShortcutSpec("tv:5", "5", "Yard"),
            ),
            shortcutSpecs(all, "4"),
        )
        assertEquals(listOf("1", "3", "4", "5"), shortcutSpecs(all, null).map { it.deviceId })
        assertEquals(listOf("1", "3"), shortcutSpecs(all, "2", max = 2).map { it.deviceId })
        assertEquals(emptyList<ShortcutSpec>(), shortcutSpecs(listOf(kitchen), null))
        assertEquals(emptyList<ShortcutSpec>(), shortcutSpecs(all, null, max = 0))
        assertEquals("tv:abc", shortcutId("abc"))
    }

    @Test
    fun renamedTvsUseTheirLocalName() {
        assertEquals("Wall Art", shortcutSpecs(listOf(wall), null).single().label)
    }

    @Test
    fun widgetLayoutByWidth() {
        assertEquals(WidgetLayout.COMPACT, widgetLayoutFor(110))
        assertEquals(WidgetLayout.COMPACT, widgetLayoutFor(179))
        assertEquals(WidgetLayout.WIDE, widgetLayoutFor(180))
        assertEquals(WidgetLayout.WIDE, widgetLayoutFor(320))
        // Unknown size (no options yet): the default 3x1 layout.
        assertEquals(WidgetLayout.WIDE, widgetLayoutFor(0))
    }

    @Test
    fun launchRouteForTileWidgetAndShortcutIds() {
        val paired = all.filter { it.paired }.map { it.id }.toSet()
        assertEquals(listOf("home", "remote:4"), BackStack.forLaunch("4") { it in paired })
        assertEquals(listOf("home"), BackStack.forLaunch("2") { it in paired })
        assertEquals(listOf("home"), BackStack.forLaunch("forgotten") { it in paired })
    }
}
