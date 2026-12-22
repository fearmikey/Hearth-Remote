package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.apps.BuiltInApp
import com.fearmikey.hearthremote.apps.BuiltInApps
import com.fearmikey.hearthremote.ui.remote.appInitial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BuiltInAppsTest {
    @Test
    fun mapsAppleBundleIds() {
        val expected = mapOf(
            "com.apple.TVAppStore" to BuiltInApp.APP_STORE,
            "com.apple.Arcade" to BuiltInApp.ARCADE,
            "com.apple.TVHomeSharing" to BuiltInApp.COMPUTERS,
            "com.apple.TVMusic" to BuiltInApp.MUSIC,
            "com.apple.TVPhotos" to BuiltInApp.PHOTOS,
            "com.apple.TVSearch" to BuiltInApp.SEARCH,
            "com.apple.TVSettings" to BuiltInApp.SETTINGS,
            "com.apple.TVWatchList" to BuiltInApp.TV,
            "com.apple.TVMovies" to BuiltInApp.MOVIES,
            "com.apple.TVShows" to BuiltInApp.TV_SHOWS,
            "com.apple.podcasts" to BuiltInApp.PODCASTS,
            "com.apple.Fitness" to BuiltInApp.FITNESS,
            "com.apple.facetime" to BuiltInApp.FACETIME,
            "com.apple.Sing" to BuiltInApp.SING,
            "com.apple.appleevents" to BuiltInApp.APPLE_EVENTS,
        )
        expected.forEach { (id, app) -> assertEquals(id, app, BuiltInApps.find(id, null)) }
        assertEquals(BuiltInApp.entries.toSet(), expected.values.toSet())
    }

    @Test
    fun bundleIdWinsOverLocalizedName() {
        // Names as a Swedish Apple TV reports them (recorded in pyatv's protocol docs).
        assertEquals(BuiltInApp.MUSIC, BuiltInApps.find("com.apple.TVMusic", "Musik"))
        assertEquals(BuiltInApp.PHOTOS, BuiltInApps.find("com.apple.TVPhotos", "Bilder"))
        assertEquals(BuiltInApp.COMPUTERS, BuiltInApps.find("com.apple.TVHomeSharing", "Datorer"))
    }

    @Test
    fun bundleIdIsCaseInsensitive() {
        assertEquals(BuiltInApp.TV, BuiltInApps.find("COM.APPLE.tvwatchlist", "Whatever"))
        assertEquals(BuiltInApp.FACETIME, BuiltInApps.byBundleId(" com.apple.FaceTime "))
    }

    @Test
    fun nameFallbackForOtherAppleIds() {
        assertEquals(BuiltInApp.MUSIC, BuiltInApps.find("com.apple.TVMusic2", "MUSIC"))
        assertEquals(BuiltInApp.TV, BuiltInApps.find("com.apple.tv", "Apple TV"))
        assertEquals(BuiltInApp.TV_SHOWS, BuiltInApps.find("com.apple.Shows", "  tv   Shows "))
        // The TV sends "App Store" with a no-break space.
        assertEquals(BuiltInApp.APP_STORE, BuiltInApps.find("com.apple.NewStore", "App\u00A0Store"))
        assertEquals(BuiltInApp.FITNESS, BuiltInApps.find("com.apple.Seymour", "Fitness+"))
        // A name-only match is not a bundle-id match: such ids may still be looked up online.
        assertNull(BuiltInApps.byBundleId("com.apple.TVMusic2"))
    }

    @Test
    fun thirdPartyAppsNeverMatchByName() {
        assertNull(BuiltInApps.find("com.example.music", "Music"))
        assertNull(BuiltInApps.find("com.plexapp.plex", "Settings"))
        assertNull(BuiltInApps.find("", "Photos"))
    }

    @Test
    fun unknownAppsKeepTheLetterTile() {
        assertNull(BuiltInApps.find("com.example.hearth.fakeone", "Fake One"))
        assertNull(BuiltInApps.find("com.apple.unknownthing", "Something New"))
        assertNull(BuiltInApps.find("com.netflix.Netflix", "Netflix"))
        assertEquals("F", appInitial("Fake One", "com.example.hearth.fakeone"))
    }

    @Test
    fun namesAreNormalized() {
        assertEquals("app store", BuiltInApps.normalizeName(" App\u00A0 Store\u00A0"))
        BuiltInApp.entries.forEach { app ->
            app.names.forEach { assertEquals(it, BuiltInApps.normalizeName(it)) }
        }
    }
}
