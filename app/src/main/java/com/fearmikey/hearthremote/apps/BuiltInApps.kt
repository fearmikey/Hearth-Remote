package com.fearmikey.hearthremote.apps

/**
 * Apple's built-in tvOS apps. The App Store lookup has no icon for most of them, so Hearth draws
 * its own original tiles (see ui/remote/BuiltInAppIcons.kt). These are local: shown whether or not
 * Settings → Show app icons is on, and never looked up online.
 *
 * Bundle ids from Apple's "Bundle IDs for Apple TV Apple apps" (Apple Platform Deployment guide);
 * Apple Events from pyatv's protocol docs (an app list recorded from a real Apple TV).
 * [names] are lowercase English names, used only for `com.apple.*` ids that are not in [ids]
 * (a renamed id on another tvOS version). The TV reports names in its own language, so the bundle
 * id is the main key.
 */
enum class BuiltInApp(val ids: List<String>, val names: List<String>, val colorTop: Long, val colorBottom: Long) {
    APP_STORE(listOf("com.apple.TVAppStore"), listOf("app store"), 0xFF42A5F5, 0xFF1251B5),
    ARCADE(listOf("com.apple.Arcade"), listOf("arcade", "apple arcade"), 0xFFFF6E6E, 0xFFC2185B),
    COMPUTERS(listOf("com.apple.TVHomeSharing"), listOf("computers", "home sharing"), 0xFF26C6DA, 0xFF00727F),
    MUSIC(listOf("com.apple.TVMusic"), listOf("music", "apple music"), 0xFFFF9A62, 0xFFE0306B),
    PHOTOS(listOf("com.apple.TVPhotos"), listOf("photos"), 0xFFFFA000, 0xFFE2560F),
    SEARCH(listOf("com.apple.TVSearch"), listOf("search"), 0xFF7E8CE0, 0xFF303F9F),
    SETTINGS(listOf("com.apple.TVSettings"), listOf("settings"), 0xFF90A4AE, 0xFF455A64),
    TV(listOf("com.apple.TVWatchList"), listOf("tv", "apple tv"), 0xFF565C6B, 0xFF1C1F26),
    MOVIES(listOf("com.apple.TVMovies"), listOf("movies", "itunes movies"), 0xFF9C7CF0, 0xFF4527A0),
    TV_SHOWS(listOf("com.apple.TVShows"), listOf("tv shows", "itunes tv shows"), 0xFF4DB6AC, 0xFF00695C),
    PODCASTS(listOf("com.apple.podcasts"), listOf("podcasts", "apple podcasts"), 0xFFD38BF0, 0xFF7B1FA2),
    FITNESS(listOf("com.apple.Fitness"), listOf("fitness", "fitness+", "apple fitness", "apple fitness+"), 0xFF8CC63F, 0xFF2E7A1A),
    FACETIME(listOf("com.apple.facetime"), listOf("facetime"), 0xFF4FC3F7, 0xFF0277BD),
    SING(listOf("com.apple.Sing"), listOf("sing", "apple music sing"), 0xFFF48FB1, 0xFFAD1457),
    APPLE_EVENTS(listOf("com.apple.appleevents"), listOf("apple events"), 0xFF4A5FA8, 0xFF151C3F),
}

object BuiltInApps {
    private val byId: Map<String, BuiltInApp> =
        BuiltInApp.entries.flatMap { app -> app.ids.map { it.lowercase() to app } }.toMap()
    private val byName: Map<String, BuiltInApp> =
        BuiltInApp.entries.flatMap { app -> app.names.map { it to app } }.toMap()

    /** Built-in app by bundle id only (case-insensitive). Used to keep these ids off the network. */
    fun byBundleId(bundleId: String): BuiltInApp? = byId[bundleId.trim().lowercase()]

    /**
     * Built-in app for a TV app entry: by bundle id, else by name for other `com.apple.` ids
     * (case-insensitive, any whitespace incl. the TV's no-break space in "App Store"). Third-party
     * apps never match by name, so an app called "Music" from another developer keeps its own tile.
     */
    fun find(bundleId: String, name: String?): BuiltInApp? {
        byBundleId(bundleId)?.let { return it }
        if (name == null || !bundleId.trim().startsWith("com.apple.", ignoreCase = true)) return null
        return byName[normalizeName(name)]
    }

    internal fun normalizeName(name: String): String =
        name.trim { it.isWhitespace() || it == '\u00A0' }
            .split(Regex("[\\s\\u00A0\\u202F]+"))
            .joinToString(" ")
            .lowercase()
}
