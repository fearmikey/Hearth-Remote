package com.fearmikey.hearthremote.core.companion

import com.fearmikey.hearthremote.core.api.MediaCommand
import com.fearmikey.hearthremote.core.api.PowerState
import com.fearmikey.hearthremote.core.api.PressType
import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.core.api.TouchPhase
import com.fearmikey.hearthremote.core.crypto.toHex
import com.fearmikey.hearthremote.core.hap.Tlv8
import com.fearmikey.hearthremote.core.hap.TlvTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionMessagesTest {
    @Test fun everyKeyButSiriHasAHidCode() {
        val expected = mapOf(
            RemoteKey.UP to 1, RemoteKey.DOWN to 2, RemoteKey.LEFT to 3, RemoteKey.RIGHT to 4,
            RemoteKey.MENU to 5, RemoteKey.SELECT to 6, RemoteKey.HOME to 7, RemoteKey.VOLUME_UP to 8,
            RemoteKey.VOLUME_DOWN to 9, RemoteKey.SCREENSAVER to 11, RemoteKey.PLAY_PAUSE to 14,
            RemoteKey.CHANNEL_UP to 15, RemoteKey.CHANNEL_DOWN to 16, RemoteKey.GUIDE to 17,
            RemoteKey.CONTROL_CENTER to 19,
        )
        for (key in RemoteKey.entries) {
            assertEquals(key.name, expected[key], CompanionMessages.hidFor(key)?.code)
        }
        assertNull(CompanionMessages.hidFor(RemoteKey.SIRI))
    }

    @Test fun controlCenterIsAlwaysAPageDownTap() {
        val pd = HidCommand.PAGE_DOWN
        val tap = listOf(HidStep(pd, true), HidStep(pd, false))
        for (type in PressType.entries) assertEquals(tap, CompanionMessages.pressPlanFor(RemoteKey.CONTROL_CENTER, type))
        val h = HidCommand.HOME
        assertEquals(listOf(HidStep(h, true, 1000), HidStep(h, false)), CompanionMessages.pressPlanFor(RemoteKey.HOME, PressType.HOLD))
        assertNull(CompanionMessages.pressPlanFor(RemoteKey.SIRI, PressType.TAP))
    }

    @Test fun pressPlansFollowPyatv() {
        val c = HidCommand.SELECT
        assertEquals(listOf(HidStep(c, true), HidStep(c, false)), CompanionMessages.pressPlan(c, PressType.TAP))
        assertEquals(
            listOf(HidStep(c, true), HidStep(c, false), HidStep(c, true), HidStep(c, false)),
            CompanionMessages.pressPlan(c, PressType.DOUBLE_TAP),
        )
        assertEquals(listOf(HidStep(c, true, 1000), HidStep(c, false)), CompanionMessages.pressPlan(c, PressType.HOLD))
    }

    @Test fun hidAndMediaContent() {
        assertEquals(mapOf("_hBtS" to 1, "_hidC" to 13), CompanionMessages.hid(HidCommand.WAKE, true))
        assertEquals(mapOf("_hBtS" to 2, "_hidC" to 12), CompanionMessages.hid(HidCommand.SLEEP, false))
        assertEquals(listOf(1, 2, 3, 4), MediaCommand.entries.map { CompanionMessages.mediaFor(it).code })
        assertEquals(mapOf("_mcc" to 3), CompanionMessages.mediaControl(MediaControlCommand.NEXT_TRACK))
    }

    @Test fun touchMappingClampsToThePad() {
        assertEquals(1, CompanionMessages.touchPhaseCode(TouchPhase.DOWN))
        assertEquals(3, CompanionMessages.touchPhaseCode(TouchPhase.MOVE))
        assertEquals(4, CompanionMessages.touchPhaseCode(TouchPhase.UP))
        val e = CompanionMessages.touchEvent(42, -5, 1500, TouchPhase.DOWN)
        assertEquals(listOf("_ns", "_tFg", "_cx", "_tPh", "_cy"), e.keys.toList())
        assertEquals(0, e["_cx"])
        assertEquals(1000, e["_cy"])
        assertEquals(1, e["_tPh"])
    }

    @Test fun launchUsesUrlKeyForUrlsAndSchemes() {
        assertEquals(mapOf("_bundleID" to "com.apple.TVMusic"), CompanionMessages.launchApp("com.apple.TVMusic"))
        assertEquals(mapOf("_urlS" to "https://tv.apple.com/show/1"), CompanionMessages.launchApp("https://tv.apple.com/show/1"))
        assertEquals(mapOf("_urlS" to "netflix:"), CompanionMessages.launchApp("netflix:"))
    }

    @Test fun volumeFromMediaControlFlags() {
        assertEquals(true, CompanionMessages.volumeFromMediaControlFlags(mapOf("_mcF" to 256L)))
        assertEquals(true, CompanionMessages.volumeFromMediaControlFlags(mapOf("_mcF" to 0x0703L)))
        assertEquals(false, CompanionMessages.volumeFromMediaControlFlags(mapOf("_mcF" to 0x0003L)))
        assertEquals(false, CompanionMessages.volumeFromMediaControlFlags(mapOf("_mcF" to 0L)))
        assertEquals(null, CompanionMessages.volumeFromMediaControlFlags(emptyMap<String, Any>()))
        assertEquals(null, CompanionMessages.volumeFromMediaControlFlags(null))
    }

    @Test fun volumeMessagesMatchPyatv() {
        assertEquals(mapOf("_mcc" to 5), CompanionMessages.getVolume())
        assertEquals(mapOf("_mcc" to 6, "_vol" to 0.25), CompanionMessages.setVolume(0.25f))
        // Golden bytes from pyatv opack.pack({"_mcc": 5}) and ({"_mcc": 6, "_vol": 0.25}).
        assertEquals("e1445f6d63630d", Opack.encode(CompanionMessages.getVolume()).toHex())
        assertEquals("e2445f6d63630e445f766f6c36000000000000d03f", Opack.encode(CompanionMessages.setVolume(0.25f)).toHex())
        assertEquals(1.0, CompanionMessages.setVolume(1.7f)["_vol"])
        assertEquals(0.0, CompanionMessages.setVolume(-0.2f)["_vol"])
        assertEquals(0.0, CompanionMessages.setVolume(Float.NaN)["_vol"])
    }

    @Test fun volumeLevelFromGetVolumeResponse() {
        assertEquals(0.1f, CompanionMessages.volumeLevel(mapOf("_vol" to 0.1))!!, 1e-6f)
        assertEquals(0f, CompanionMessages.volumeLevel(mapOf("_vol" to 0L))!!, 0f)
        assertEquals(1f, CompanionMessages.volumeLevel(mapOf("_vol" to 1L))!!, 0f)
        assertNull(CompanionMessages.volumeLevel(null))
        assertNull(CompanionMessages.volumeLevel(emptyMap<String, Any>()))
        assertNull(CompanionMessages.volumeLevel(mapOf("_vol" to "loud")))
        assertNull(CompanionMessages.volumeLevel(mapOf("_vol" to Double.NaN)))
        assertNull(CompanionMessages.volumeLevel(mapOf("_vol" to 42.0))) // a 0..100 scale is not what pyatv sees
        assertNull(CompanionMessages.volumeLevel(mapOf("_vol" to -0.5)))
    }

    @Test fun powerFromSystemStatus() {
        assertEquals(PowerState.OFF, CompanionMessages.powerFromSystemStatus(1))
        assertEquals(PowerState.ON, CompanionMessages.powerFromSystemStatus(2))
        assertEquals(PowerState.ON, CompanionMessages.powerFromSystemStatus(3))
        assertEquals(PowerState.ON, CompanionMessages.powerFromSystemStatus(4))
        assertEquals(PowerState.UNKNOWN, CompanionMessages.powerFromSystemStatus(0))
        assertEquals(PowerState.UNKNOWN, CompanionMessages.powerFromSystemStatus(null))
    }

    @Test fun parsesAppsSortedByName() {
        val apps = CompanionMessages.parseApps(mapOf("com.netflix.Netflix" to "Netflix", "com.apple.TVMusic" to "Music", "x" to 5L))
        assertEquals(listOf("Music", "Netflix", "x"), apps.map { it.name })
        assertEquals("com.apple.TVMusic", apps[0].bundleId)
    }

    @Test fun sessionIdsCombine() {
        assertEquals((5555L shl 32) or 0xFFFFFFFFL, CompanionMessages.combinedSid(5555, 0xFFFFFFFFL))
        val stop = CompanionMessages.sessionStop(-1L)
        assertEquals(Opack.SizedInt(-1L, 8), stop["_sid"])
        assertEquals("33ffffffffffffffff", Opack.encode(stop["_sid"]).joinToString("") { "%02x".format(it) })
    }

    @Test fun stableIdsAreDeterministic() {
        val id = "ABC".toByteArray()
        assertEquals(CompanionMessages.stableRpId(id), CompanionMessages.stableRpId(id))
        assertEquals(12, CompanionMessages.stableRpId(id).length)
        assertTrue(Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$").matches(CompanionMessages.stablePubId(id)))
        assertFalse(CompanionMessages.stableRpId(id) == CompanionMessages.stableRpId("ABD".toByteArray()))
    }

    @Test fun pairingCarriers() {
        val tlv = Tlv8.encode(TlvTag.STATE to Tlv8.byte(1))
        assertEquals(listOf("_pd", "_pwTy"), CompanionMessages.pairSetup(tlv).keys.toList())
        assertEquals(4, CompanionMessages.pairVerify(tlv, first = true)["_auTy"])
        assertEquals(listOf("_pd"), CompanionMessages.pairVerify(tlv, first = false).keys.toList())
        val (tag, value) = companionNameTlv("Hearth Remote")
        assertEquals(TlvTag.NAME, tag)
        assertEquals(mapOf("name" to "Hearth Remote"), Opack.decode(value))
    }
}
