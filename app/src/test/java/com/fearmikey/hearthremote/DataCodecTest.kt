package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.data.AppSettings
import com.fearmikey.hearthremote.data.DeviceCodec
import com.fearmikey.hearthremote.data.PadMode
import com.fearmikey.hearthremote.data.SavedDevice
import com.fearmikey.hearthremote.data.SettingsCodec
import com.fearmikey.hearthremote.data.SwipeMode
import com.fearmikey.hearthremote.data.TouchSensitivity
import com.fearmikey.hearthremote.data.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataCodecTest {
    @Test
    fun settingsRoundTrip() {
        val s = AppSettings(
            themeMode = ThemeMode.DARK, dynamicColor = false, pureBlack = true, haptics = false,
            volumeKeys = false, keepScreenOn = false, notificationRemote = false, swipeMode = SwipeMode.TOUCH, padMode = PadMode.DPAD, touchSensitivity = TouchSensitivity.LOW,
            setupGuideShown = true, setupBannerDismissed = true, nowPlayingHintDismissed = true, pinHintDismissed = true, appIcons = true, showDemoDevice = false,
            lastSeenVersionCode = 7, lastSeenVersionName = "0.4.1",
        )
        assertEquals(s, SettingsCodec.decode(SettingsCodec.encode(s)))
    }

    @Test
    fun settingsDefaultsWhenEmptyOrMalformed() {
        assertEquals(AppSettings(), SettingsCodec.decode(emptyMap<String, Any>()))
        val bad = mapOf(
            SettingsCodec.THEME to "PURPLE", SettingsCodec.SWIPE to 3, SettingsCodec.HAPTICS to "yes",
            SettingsCodec.PAD to null,
            SettingsCodec.LAST_SEEN_CODE to "2", SettingsCodec.LAST_SEEN_NAME to 2,
        )
        assertEquals(AppSettings(), SettingsCodec.decode(bad))
    }

    @Test
    fun touchStoredAsTheOldDefaultBecomesArrowsButANewChoiceStays() {
        assertEquals(SwipeMode.ARROWS, SettingsCodec.decode(mapOf("setting.swipe_mode" to "TOUCH")).swipeMode)
        val chosen = mapOf("setting.swipe_mode" to "TOUCH") + SettingsCodec.encode(AppSettings(swipeMode = SwipeMode.TOUCH))
        assertEquals(SwipeMode.TOUCH, SettingsCodec.decode(chosen).swipeMode)
    }

    @Test
    fun settingsDefaultsAreTheDocumentedOnes() {
        val d = AppSettings()
        assertEquals(ThemeMode.SYSTEM, d.themeMode)
        assertTrue(d.haptics && d.volumeKeys && d.keepScreenOn)
        assertTrue(d.notificationRemote)
        assertTrue(d.dynamicColor)
        assertFalse(d.pureBlack)
        assertFalse(d.appIcons)
        assertEquals(SwipeMode.ARROWS, d.swipeMode)
        assertEquals(PadMode.TOUCHPAD, d.padMode)
        assertEquals(TouchSensitivity.MEDIUM, d.touchSensitivity)
    }

    private val full = SavedDevice(
        id = "AA:BB:CC:DD:EE:FF", name = "Living Room | 4K", host = "fe80::1%wlan0", companionPort = 49153,
        airPlayPort = 7000, model = "AppleTV14,1", companionCredentials = "aa:bb:cc:dd", airPlayCredentials = "11:22:33:44",
        customName = "Den TV (upstairs)", manual = true,
    )

    @Test
    fun deviceRoundTripWithSeparatorsAndUnicode() {
        assertEquals(full, DeviceCodec.decode(DeviceCodec.encode(full)))
        val minimal = SavedDevice("manual:10.0.0.5", "10.0.0.5", "10.0.0.5")
        assertEquals(minimal, DeviceCodec.decode(DeviceCodec.encode(minimal)))
        val uni = full.copy(customName = "Wohnzimmer – Fernseher ✓")
        assertEquals(uni, DeviceCodec.decode(DeviceCodec.encode(uni)))
    }

    @Test
    fun malformedDevicesAreSkipped() {
        assertNull(DeviceCodec.decode(""))
        assertNull(DeviceCodec.decode("v9|a|b|c|||||||0"))
        assertNull(DeviceCodec.decode("v1|a|b"))
        assertNull(DeviceCodec.decode("v1||name|host|||||||0")) // no id
        val badPort = DeviceCodec.encode(full).replace("|49153|", "|99999|")
        assertNull(DeviceCodec.decode(badPort)!!.companionPort)
    }

    @Test
    fun decodeAllFiltersAndSorts() {
        val b = full.copy(id = "b", customName = "beta")
        val a = full.copy(id = "a", customName = "Alpha")
        val values = mapOf(
            DeviceCodec.key("b") to DeviceCodec.encode(b),
            DeviceCodec.key("a") to DeviceCodec.encode(a),
            DeviceCodec.key("x") to "garbage",
            SettingsCodec.THEME to "DARK",
            "device:n" to 5,
        )
        assertEquals(listOf(a, b), DeviceCodec.decodeAll(values))
    }

    @Test
    fun displayNamePrefersLocalName() {
        assertEquals("Den TV (upstairs)", full.displayName)
        assertEquals("Living Room | 4K", full.copy(customName = " ").displayName)
        assertTrue(full.paired && full.nowPlayingPaired)
        assertFalse(full.copy(companionCredentials = null).paired)
    }
}
