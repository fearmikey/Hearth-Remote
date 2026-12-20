package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.core.api.AppleTv
import com.fearmikey.hearthremote.core.api.ServiceRecord
import com.fearmikey.hearthremote.data.SavedDevice
import com.fearmikey.hearthremote.tv.TYPE_AIRPLAY
import com.fearmikey.hearthremote.tv.TYPE_COMPANION
import com.fearmikey.hearthremote.tv.buildDeviceList
import com.fearmikey.hearthremote.tv.fallbackMerge
import com.fearmikey.hearthremote.tv.isControllableAppleTv
import com.fearmikey.hearthremote.tv.mergeRecordsSafely
import com.fearmikey.hearthremote.tv.modelName
import com.fearmikey.hearthremote.tv.normalizeHost
import com.fearmikey.hearthremote.tv.normalizeType
import com.fearmikey.hearthremote.tv.parsePort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceListTest {
    private val companion = ServiceRecord(TYPE_COMPANION, "Living Room", "192.168.1.40", 49153, mapOf("rpMd" to "AppleTV6,2"))
    private val airplay = ServiceRecord(TYPE_AIRPLAY, "Living Room", "192.168.1.40", 7000, mapOf("deviceid" to "aa:bb:cc:dd:ee:ff", "model" to "AppleTV14,1"))

    @Test
    fun fallbackMergeJoinsBothServicesOfOneBox() {
        val tvs = fallbackMerge(listOf(companion, airplay, companion.copy(instanceName = "Bedroom", host = "192.168.1.41")))
        assertEquals(2, tvs.size)
        val lr = tvs.first { it.name == "Living Room" }
        assertEquals("AA:BB:CC:DD:EE:FF", lr.id)
        assertEquals(49153, lr.companionPort)
        assertEquals(7000, lr.airPlayPort)
        assertEquals("AppleTV14,1", lr.model)
        val bed = tvs.first { it.name == "Bedroom" }
        assertEquals("name:Bedroom", bed.id)
        assertEquals("AppleTV6,2", bed.model)
        assertNull(bed.airPlayPort)
    }

    @Test
    fun safeMergeNeverThrows() {
        // Uses the core's merge when implemented, else the fallback: one box either way.
        assertEquals(1, mergeRecordsSafely(listOf(companion, airplay)).size)
        assertTrue(mergeRecordsSafely(emptyList()).isEmpty())
    }

    @Test
    fun onlyControllableAppleTvsAreListed() {
        assertTrue(isControllableAppleTv(AppleTv("a", "TV", "h", 49153, 7000, "AppleTV11,1")))
        assertTrue(isControllableAppleTv(AppleTv("a", "TV", "h", 49153, null, null)))
        assertFalse(isControllableAppleTv(AppleTv("a", "HomePod", "h", 49153, 7000, "AudioAccessory5,1")))
        assertFalse(isControllableAppleTv(AppleTv("a", "Smart TV", "h", null, 7000, null)))
    }

    @Test
    fun savedDevicesMatchByIdThenHostAndTakeTheNewAddress() {
        val paired = SavedDevice("id1", "Living Room", "192.168.1.10", 49153, 7000, "AppleTV14,1", companionCredentials = "c")
        val manual = SavedDevice("manual:192.168.1.41", "192.168.1.41", "192.168.1.41", 49153, 7000, manual = true)
        val gone = SavedDevice("id9", "Basement", "192.168.1.99", 49153, companionCredentials = "c")
        val found = listOf(
            AppleTv("id1", "Living Room", "192.168.1.50", 49153, 7000, "AppleTV14,1"), // moved via DHCP
            AppleTv("name:Bedroom", "Bedroom", "192.168.1.41", 49154, null, null),       // the manual entry
            AppleTv("id3", "Kitchen", "192.168.1.42", 49153, 7000, "AppleTV5,3"),
            AppleTv("hp", "HomePod", "192.168.1.43", 49153, 7000, "AudioAccessory5,1"),
        )
        val list = buildDeviceList(listOf(manual, gone, paired), found)
        // Paired first (by name), then unpaired saved, then discovered-only; the HomePod is dropped.
        assertEquals(listOf("id9", "id1", "manual:192.168.1.41", "id3"), list.map { it.id })
        val lr = list[1]
        assertTrue(lr.online && lr.paired)
        assertEquals("192.168.1.50", lr.host)
        assertFalse(list[0].online)
        val m = list[2]
        assertTrue(m.online && m.manual && !m.paired)
        assertEquals(49154, m.companionPort)
        assertNull(list[3].saved)
    }

    @Test
    fun hostAndPortParsing() {
        assertEquals("192.168.1.40", normalizeHost("  192.168.1.40 "))
        assertEquals("fe80::1", normalizeHost("[fe80::1]"))
        assertEquals("apple-tv.local", normalizeHost("apple-tv.local"))
        assertNull(normalizeHost(""))
        assertNull(normalizeHost("http://x/y"))
        assertNull(normalizeHost("a b"))
        assertEquals(49153, parsePort("", 49153))
        assertEquals(7001, parsePort(" 7001 ", 7000))
        assertNull(parsePort("0", 7000))
        assertNull(parsePort("70000", 7000))
        assertNull(parsePort("x", 7000))
    }

    @Test
    fun serviceTypesAndModels() {
        assertEquals(TYPE_COMPANION, normalizeType("._companion-link._tcp"))
        assertEquals(TYPE_AIRPLAY, normalizeType("_airplay._tcp.local."))
        assertNull(normalizeType("_raop._tcp"))
        assertNull(normalizeType(null))
        assertEquals("Apple TV 4K (3rd generation)", modelName("AppleTV14,1"))
        assertEquals("Apple TV HD", modelName("AppleTV5,3"))
        assertNull(modelName("AppleTV99,1"))
        assertNull(modelName(null))
    }
}
