package com.fearmikey.hearthremote.core.discovery

import com.fearmikey.hearthremote.core.api.AppleTv
import com.fearmikey.hearthremote.core.api.HearthCore
import com.fearmikey.hearthremote.core.api.ServiceRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TXT maps modeled on pyatv's scripts/fake_device.py and real tvOS 17 announcements. */
class RecordMergerTest {
    private val livingCompanion = ServiceRecord(
        "_companion-link._tcp", "Living Room", "192.168.1.20", 49153,
        mapOf(
            "rpMac" to "0", "rpHN" to "88f979f04023", "rpFl" to "0x36782", "rpHA" to "9948cfb6da55",
            "rpVr" to "715.2", "rpMd" to "AppleTV14,1", "rpAD" to "657c1b9d3484", "rpHI" to "91756a18d8e5",
            "rpBA" to "9D:19:F9:74:65:EA", "rpMRtID" to "5d4b6bb1-6a2c-4e0a-a3c6-3c5bd1b0b1aa",
        ),
    )
    private val livingAirPlay = ServiceRecord(
        "_airplay._tcp", "Living Room", "192.168.1.20", 7000,
        mapOf(
            "acl" to "0", "deviceid" to "a8:51:ab:12:34:56", "features" to "0x4A7FDFD5,0xBC177FDE",
            "flags" to "0x18644", "model" to "AppleTV14,1", "pi" to "4ee5af58-7e5d-465a-935e-82e4db74385d",
            "protovers" to "1.1", "srcvers" to "770.8.1", "osvers" to "18.2", "vv" to "2",
        ),
    )
    private val homePodAirPlay = ServiceRecord(
        "_airplay._tcp", "Kitchen", "192.168.1.30", 7000,
        mapOf("deviceid" to "D0:03:4B:00:00:01", "model" to "AudioAccessory5,1", "features" to "0x4A7FDFD5,0xBC155FDE"),
    )
    private val homePodCompanion = ServiceRecord(
        "_companion-link._tcp", "Kitchen", "192.168.1.30", 49153,
        mapOf("rpMd" to "AudioAccessory5,1", "rpFl" to "0x627B2", "rpVr" to "715.2"),
    )
    private val macCompanion = ServiceRecord(
        "_companion-link._tcp", "Michael's MacBook Pro", "192.168.1.40", 51000,
        mapOf("rpMd" to "MacBookPro18,3", "rpFl" to "0x20000"),
    )

    @Test fun mergesOneBoxAndPrefersAirPlayDeviceId() {
        val tvs = HearthCore.mergeRecords(listOf(livingCompanion, livingAirPlay))
        assertEquals(
            listOf(AppleTv("A8:51:AB:12:34:56", "Living Room", "192.168.1.20", 49153, 7000, "AppleTV14,1")),
            tvs,
        )
    }

    @Test fun companionOnlyUsesRpMRtIDThenRpBA() {
        assertEquals("5D4B6BB1-6A2C-4E0A-A3C6-3C5BD1B0B1AA", RecordMerger.merge(listOf(livingCompanion)).single().id)
        val noMrt = livingCompanion.copy(txt = livingCompanion.txt - "rpMRtID")
        assertEquals("9D:19:F9:74:65:EA", RecordMerger.merge(listOf(noMrt)).single().id)
        val bare = livingCompanion.copy(txt = mapOf("rpMd" to "AppleTV6,2", "rpHI" to "91756A18D8E5"))
        assertEquals("91756a18d8e5", RecordMerger.merge(listOf(bare)).single().id)
        val nothing = livingCompanion.copy(txt = emptyMap())
        val tv = RecordMerger.merge(listOf(nothing)).single()
        assertEquals("Living Room@192.168.1.20", tv.id)
        assertNull(tv.model)
        assertNull(tv.airPlayPort)
    }

    @Test fun dropsHomePodsAndMacsButKeepsUnknownModels() {
        val unknown = ServiceRecord("_airplay._tcp", "Bedroom", "192.168.1.50", 7000, mapOf("deviceid" to "11:22:33:44:55:66"))
        val tvs = RecordMerger.merge(listOf(homePodAirPlay, homePodCompanion, macCompanion, livingAirPlay, livingCompanion, unknown))
        assertEquals(listOf("Bedroom", "Living Room"), tvs.map { it.name })
        assertNull(tvs[0].model)
    }

    @Test fun mergesAcrossAddressFamiliesByNameAndPrefersIpv4() {
        val v6 = livingAirPlay.copy(host = "fe80::1c2d:3e4f:5a6b:7c8d")
        val tv = RecordMerger.merge(listOf(v6, livingCompanion)).single()
        assertEquals("192.168.1.20", tv.host)
        assertEquals(49153, tv.companionPort)
        assertEquals(7000, tv.airPlayPort)
    }

    @Test fun separateBoxesStaySeparate() {
        val bedroomCompanion = ServiceRecord(
            "_companion-link._tcp", "Bedroom", "192.168.1.21", 49153,
            mapOf("rpMd" to "AppleTV11,1", "rpMRtID" to "11111111-2222-3333-4444-555555555555"),
        )
        val bedroomAirPlay = ServiceRecord(
            "_airplay._tcp", "Bedroom", "192.168.1.21", 7000,
            mapOf("deviceid" to "AA:BB:CC:00:11:22", "model" to "AppleTV11,1"),
        )
        val tvs = RecordMerger.merge(listOf(livingCompanion, bedroomAirPlay, livingAirPlay, bedroomCompanion))
        assertEquals(listOf("AA:BB:CC:00:11:22", "A8:51:AB:12:34:56"), tvs.map { it.id })
        assertEquals(listOf("AppleTV11,1", "AppleTV14,1"), tvs.map { it.model })
    }

    @Test fun acceptsTypeVariantsLowercaseKeysAndEscapedNames() {
        val r = ServiceRecord(
            "_airplay._tcp.local.", "Living\\032Room", "192.168.1.20", 7000,
            mapOf("deviceid" to "a8:51:ab:12:34:56", "model" to "AppleTV14,1"),
        )
        val c = livingCompanion.copy(type = "_companion-link._tcp.", txt = livingCompanion.txt.mapKeys { it.key.lowercase() })
        val tv = RecordMerger.merge(listOf(r, c)).single()
        assertEquals("Living Room", tv.name)
        assertEquals("AppleTV14,1", tv.model)
        assertEquals(49153, tv.companionPort)
    }

    @Test fun ignoresOtherServiceTypes() {
        val raop = ServiceRecord("_raop._tcp", "A851AB123456@Living Room", "192.168.1.20", 7000, mapOf("am" to "AppleTV14,1"))
        assertTrue(RecordMerger.merge(listOf(raop)).isEmpty())
        assertTrue(RecordMerger.merge(emptyList()).isEmpty())
    }

    @Test fun duplicateRecordsAfterAnIpChangeCollapseById() {
        val moved = livingAirPlay.copy(host = "192.168.1.99", instanceName = "Living Room (2)")
        val tvs = RecordMerger.merge(listOf(livingAirPlay, livingCompanion, moved))
        assertEquals(1, tvs.size)
    }
}
