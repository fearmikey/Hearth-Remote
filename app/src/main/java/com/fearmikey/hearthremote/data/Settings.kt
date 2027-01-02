package com.fearmikey.hearthremote.data

/** App color mode: follow the system setting or force light / dark. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** What a swipe on the touchpad sends: live touch events (like the Siri Remote) or one arrow press. */
enum class SwipeMode { TOUCH, ARROWS }

/**
 * Touchpad speed: TV pad units (of 1000) per dp of finger travel. The Siri Remote's surface is
 * about 30 mm wide, roughly 9 units per dp; a phone pad mapped 1:1 gives only about 3.
 */
enum class TouchSensitivity(val unitsPerDp: Float) { LOW(3.5f), MEDIUM(5f), HIGH(7f), MAX(10f) }

/** Control surface on the remote screen. */
enum class PadMode { TOUCHPAD, DPAD }

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** On by default: Material You colors from the wallpaper (Android 12+); older devices fall back to the ember palette. */
    val dynamicColor: Boolean = true,
    /** True black background in dark mode (OLED). */
    val pureBlack: Boolean = false,
    /** Short vibration on remote button presses. */
    val haptics: Boolean = true,
    /** Phone volume keys change the TV's volume while the remote screen is open. */
    val volumeKeys: Boolean = true,
    /** Keep the phone screen on while the remote screen is open. */
    val keepScreenOn: Boolean = true,
    /** Play/pause, skip and TV volume from a notification and the lock screen while a TV is connected. */
    val notificationRemote: Boolean = true,
    val swipeMode: SwipeMode = SwipeMode.ARROWS,
    val touchSensitivity: TouchSensitivity = TouchSensitivity.MEDIUM,
    val padMode: PadMode = PadMode.TOUCHPAD,
    /** The first-run setup guide was shown (it opens by itself only once). */
    val setupGuideShown: Boolean = false,
    /** "Finish setup" banner closed with Not now. */
    val setupBannerDismissed: Boolean = false,
    /** "Show what's playing" hint on the remote screen closed with Not now. */
    val nowPlayingHintDismissed: Boolean = false,
    /** "Long-press an app to pin it to the remote" hint in the Apps sheet closed (or an app was pinned). */
    val pinHintDismissed: Boolean = false,
    /** Real app icons from Apple's App Store lookup (internet). Off: letter tiles, nothing leaves the LAN. */
    val appIcons: Boolean = false,
    /** Debug builds only: list the in-app Demo Apple TV. */
    val showDemoDevice: Boolean = true,
    /** versionCode the user last opened ("What's new" popup); 0 = none recorded (fresh install, or 0.1.0, which predates it). */
    val lastSeenVersionCode: Int = 0,
    /** versionName the user last opened, for the skipped-versions range of "What's new"; "" = none recorded. */
    val lastSeenVersionName: String = "",
)

/**
 * Maps [AppSettings] to and from flat SharedPreferences values. Unknown or malformed values fall
 * back to the defaults, so a downgrade or a hand-edited file never crashes the app.
 */
object SettingsCodec {
    private const val P = "setting."
    const val THEME = P + "theme_mode"
    const val DYNAMIC = P + "dynamic_color"
    const val PURE_BLACK = P + "pure_black"
    const val HAPTICS = P + "haptics"
    const val VOLUME_KEYS = P + "volume_keys"
    const val KEEP_ON = P + "keep_screen_on"
    const val NOTIFICATION_REMOTE = P + "notification_remote"
    /**
     * Was "swipe_mode" up to 0.2.2, when TOUCH was the default. Every settings change stores all
     * values, so a stored TOUCH there is mostly the old default, not a choice: it is ignored.
     */
    const val SWIPE = P + "swipe_mode_2"
    const val PAD = P + "pad_mode"
    const val TOUCH_SENS = P + "touch_sensitivity"
    const val SETUP_SHOWN = P + "setup_guide_shown"
    const val SETUP_BANNER = P + "setup_banner_dismissed"
    const val NP_HINT = P + "now_playing_hint_dismissed"
    const val PIN_HINT = P + "pin_hint_dismissed"
    const val APP_ICONS = P + "app_icons"
    const val DEMO = P + "show_demo_device"
    const val LAST_SEEN_CODE = P + "last_seen_version_code"
    const val LAST_SEEN_NAME = P + "last_seen_version_name"

    fun decode(values: Map<String, *>): AppSettings {
        val d = AppSettings()
        fun bool(key: String, def: Boolean) = values[key] as? Boolean ?: def
        return AppSettings(
            themeMode = enumOr(values[THEME], d.themeMode),
            dynamicColor = bool(DYNAMIC, d.dynamicColor),
            pureBlack = bool(PURE_BLACK, d.pureBlack),
            haptics = bool(HAPTICS, d.haptics),
            volumeKeys = bool(VOLUME_KEYS, d.volumeKeys),
            keepScreenOn = bool(KEEP_ON, d.keepScreenOn),
            notificationRemote = bool(NOTIFICATION_REMOTE, d.notificationRemote),
            swipeMode = enumOr(values[SWIPE], d.swipeMode),
            padMode = enumOr(values[PAD], d.padMode),
            touchSensitivity = enumOr(values[TOUCH_SENS], d.touchSensitivity),
            setupGuideShown = bool(SETUP_SHOWN, d.setupGuideShown),
            setupBannerDismissed = bool(SETUP_BANNER, d.setupBannerDismissed),
            nowPlayingHintDismissed = bool(NP_HINT, d.nowPlayingHintDismissed),
            pinHintDismissed = bool(PIN_HINT, d.pinHintDismissed),
            appIcons = bool(APP_ICONS, d.appIcons),
            showDemoDevice = bool(DEMO, d.showDemoDevice),
            lastSeenVersionCode = (values[LAST_SEEN_CODE] as? Int)?.takeIf { it >= 0 } ?: d.lastSeenVersionCode,
            lastSeenVersionName = values[LAST_SEEN_NAME] as? String ?: d.lastSeenVersionName,
        )
    }

    fun encode(s: AppSettings): Map<String, Any> = mapOf(
        THEME to s.themeMode.name,
        DYNAMIC to s.dynamicColor,
        PURE_BLACK to s.pureBlack,
        HAPTICS to s.haptics,
        VOLUME_KEYS to s.volumeKeys,
        KEEP_ON to s.keepScreenOn,
        NOTIFICATION_REMOTE to s.notificationRemote,
        SWIPE to s.swipeMode.name,
        PAD to s.padMode.name,
        TOUCH_SENS to s.touchSensitivity.name,
        SETUP_SHOWN to s.setupGuideShown,
        SETUP_BANNER to s.setupBannerDismissed,
        NP_HINT to s.nowPlayingHintDismissed,
        PIN_HINT to s.pinHintDismissed,
        APP_ICONS to s.appIcons,
        DEMO to s.showDemoDevice,
        LAST_SEEN_CODE to s.lastSeenVersionCode,
        LAST_SEEN_NAME to s.lastSeenVersionName,
    )

    inline fun <reified E : Enum<E>> enumOr(raw: Any?, default: E): E =
        (raw as? String)?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default
}
