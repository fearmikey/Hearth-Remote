package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.core.api.AppleTv
import com.fearmikey.hearthremote.data.SavedDevice
import com.fearmikey.hearthremote.remote.SwitchAction
import com.fearmikey.hearthremote.remote.TvAvailability
import com.fearmikey.hearthremote.remote.showSwitcher
import com.fearmikey.hearthremote.remote.switchAction
import com.fearmikey.hearthremote.remote.switcherItems
import com.fearmikey.hearthremote.tv.TvCheck
import com.fearmikey.hearthremote.tv.buildDeviceList
import com.fearmikey.hearthremote.ui.BackStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvSwitcherTest {
    private val creds = "aa:bb:cc:dd"
    private val living = SavedDevice("id1", "Living Room", "192.168.1.40", 49153, 7000, "AppleTV14,1", companionCredentials = creds)
    private val bedroom = SavedDevice("id2", "Bedroom", "192.168.1.41", 49153, 7000, "AppleTV6,2", companionCredentials = creds, customName = "Kids' room")
    private val manual = SavedDevice("manual:10.0.0.5", "10.0.0.5", "10.0.0.5", 49153, 7000, manual = true)
    private val manualNamed = SavedDevice("manual:10.0.0.6", "Office", "10.0.0.6", 49153, 7000, manual = true, companionCredentials = creds)
    private val discovered = listOf(
        AppleTv("id1", "Living Room", "192.168.1.40", 49153, 7000, "AppleTV14,1"),
        AppleTv("id7", "Neighbor", "192.168.1.77", 49153, 7000, "AppleTV14,1"),
    )

    // Living Room is seen, Bedroom and the address-only TV didn't answer, Office wasn't asked yet.
    private val checks = listOf("id2", "manual:10.0.0.5").associateWith { TvCheck(reachable = false) }
    private val entries = buildDeviceList(listOf(living, bedroom, manual, manualNamed), discovered, checks)

    @Test
    fun listsSavedTvsInHomeOrderAndMarksCurrent() {
        val items = switcherItems(entries, currentId = "id2")
        // Same order as home's "Your TVs" (paired by name, then unpaired); discovered-only TVs are left out.
        assertEquals(listOf("id2", "id1", "manual:10.0.0.6", "manual:10.0.0.5"), items.map { it.id })
        assertEquals(entries.filter { it.saved != null }.map { it.id }, items.map { it.id })
        assertEquals(listOf(true, false, false, false), items.map { it.current })
        // The current TV is not moved: switching to another one keeps every row where it was.
        assertEquals(items.map { it.id }, switcherItems(entries, currentId = "id1").map { it.id })
    }

    @Test
    fun rowsCarryDisplayNameModelAndAvailability() {
        val items = switcherItems(entries, currentId = "id1").associateBy { it.id }
        assertEquals("Kids' room", items.getValue("id2").name)
        assertEquals("Apple TV 4K (3rd generation)", items.getValue("id1").subtitle)
        assertEquals("Apple TV 4K", items.getValue("id2").subtitle)
        assertEquals(TvAvailability.ONLINE, items.getValue("id1").availability)
        assertEquals(TvAvailability.OFFLINE, items.getValue("id2").availability)
        assertEquals(TvAvailability.NOT_SEEN, items.getValue("manual:10.0.0.5").availability)
        assertEquals(TvAvailability.CHECKING, items.getValue("manual:10.0.0.6").availability)
        // Manual entry still named after its address: "Added by address" (null); named one: its host.
        assertNull(items.getValue("manual:10.0.0.5").subtitle)
        assertEquals("10.0.0.6", items.getValue("manual:10.0.0.6").subtitle)
        assertFalse(items.getValue("manual:10.0.0.5").paired)
        assertTrue(items.getValue("manual:10.0.0.6").paired)
    }

    @Test
    fun unknownModelFallsBackToRawId() {
        val odd = SavedDevice("id5", "Den", "192.168.1.45", 49153, model = "AppleTV99,1", companionCredentials = creds)
        assertEquals("AppleTV99,1", switcherItems(buildDeviceList(listOf(odd), emptyList()), "id5").single().subtitle)
    }

    @Test
    fun hiddenWithOnlyOneSavedTv() {
        val one = buildDeviceList(listOf(living), discovered)
        assertFalse(showSwitcher(switcherItems(one, "id1")))
        assertFalse(showSwitcher(emptyList()))
        assertTrue(showSwitcher(switcherItems(entries, "id1")))
    }

    @Test
    fun pickingRoutesToRemoteOrPairing() {
        val items = switcherItems(entries, currentId = "id1").associateBy { it.id }
        assertEquals(SwitchAction.Stay, switchAction(items.getValue("id1")))
        assertEquals(SwitchAction.OpenRemote("id2"), switchAction(items.getValue("id2")))
        assertEquals(SwitchAction.Pair("manual:10.0.0.5"), switchAction(items.getValue("manual:10.0.0.5")))
    }

    @Test
    fun switchReplacesTheRemoteSoBackGoesHome() {
        val stack = listOf("home", "remote:id1")
        val switched = BackStack.replaceTop(stack, "remote:id2")
        assertEquals(listOf("home", "remote:id2"), switched)
        assertEquals(listOf("home"), BackStack.pop(switched))
        // Unpaired pick: pairing replaces the remote, and pairing done replaces itself with the remote.
        val pairing = BackStack.replaceTop(stack, "pair:x")
        assertEquals(listOf("home", "remote:x"), BackStack.replaceTop(pairing, "remote:x"))
    }
}
