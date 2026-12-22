package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.apps.AppIconLookup
import com.fearmikey.hearthremote.apps.IconCachePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppIconsTest {
    private fun fixture(name: String): String =
        requireNotNull(javaClass.getResource("/itunes/$name")) { "missing fixture $name" }.readText()

    @Test
    fun parsesRealLookupAnswer() {
        // Recorded from https://itunes.apple.com/lookup?bundleId=com.google.ios.youtube&entity=tvSoftware (Dec 2026),
        // trimmed to a few fields (descriptions and screenshots dropped), Apple's compact formatting kept.
        assertEquals(
            "https://is1-ssl.mzstatic.com/image/thumb/Purple221/v4/49/d6/91/49d6917f-12a2-e8bd-f995-fd5c836d598a/AppIconSmall-marketing.lsr/512x512bb.jpg",
            AppIconLookup.parseArtworkUrl(fixture("lookup_youtube_tvsoftware.json")),
        )
    }

    @Test
    fun parsesRealIosLookupAnswer() {
        // Recorded from https://itunes.apple.com/lookup?bundleId=com.netflix.Netflix (Dec 2026), trimmed: square iOS icon.
        val url = AppIconLookup.parseArtworkUrl(fixture("lookup_netflix_ios.json"))
        assertTrue(url, url!!.startsWith("https://is1-ssl.mzstatic.com/image/thumb/") && url.endsWith("/512x512bb.jpg"))
        assertTrue(AppIconLookup.isAllowedUrl(url))
    }

    @Test
    fun noResultMeansNoIcon() {
        // Apple's built-in apps (com.apple.TVWatchList) answer with resultCount 0.
        assertNull(AppIconLookup.parseArtworkUrl(fixture("lookup_no_result.json")))
        assertNull(AppIconLookup.parseArtworkUrl(""))
        assertNull(AppIconLookup.parseArtworkUrl("not json at all"))
        assertNull(AppIconLookup.parseArtworkUrl("""{"resultCount":1,"results":[{"trackName":"No art"}]}"""))
        assertNull(AppIconLookup.parseArtworkUrl("""{"resultCount":1,"results":[{"artworkUrl512":""}]}"""))
    }

    @Test
    fun fallsBackToSmallerArtworkAndUnescapes() {
        assertEquals(
            "https://is1-ssl.mzstatic.com/a/100x100bb.jpg",
            AppIconLookup.parseArtworkUrl("""{"resultCount":1,"results":[{"artworkUrl60":"https://x.mzstatic.com/60.jpg", "artworkUrl100" : "https:\/\/is1-ssl.mzstatic.com\/a\/100x100bb.jpg"}]}"""),
        )
        assertEquals(
            "https://is1-ssl.mzstatic.com/a\"b/512.jpg",
            AppIconLookup.parseArtworkUrl("""{"results":[{"artworkUrl512":"https://is1-ssl.mzstatic.com/a\"b/512.jpg"}]}"""),
        )
        assertEquals(
            "https://is1-ssl.mzstatic.com/é.jpg",
            AppIconLookup.parseArtworkUrl("""{"results":[{"artworkUrl512":"https://is1-ssl.mzstatic.com/\u00e9.jpg"}]}"""),
        )
    }

    @Test
    fun lookupUrlsTrySquareIosIconFirstThenTvStoreAndEncodeTheId() {
        assertEquals(
            listOf(
                "https://itunes.apple.com/lookup?bundleId=com.netflix.Netflix",
                "https://itunes.apple.com/lookup?bundleId=com.netflix.Netflix&entity=tvSoftware",
            ),
            AppIconLookup.lookupUrls("com.netflix.Netflix"),
        )
        assertEquals("https://itunes.apple.com/lookup?bundleId=a%26b%3Dc&entity=tvSoftware", AppIconLookup.lookupUrls("a&b=c")[1])
        AppIconLookup.lookupUrls("com.example").forEach { assertTrue(it, AppIconLookup.isAllowedUrl(it)) }
    }

    @Test
    fun hostAllowList() {
        listOf(
            "https://itunes.apple.com/lookup?bundleId=x",
            "https://is1-ssl.mzstatic.com/image/thumb/x/512x512bb.jpg",
            "https://IS5-SSL.MZSTATIC.COM/a.png",
            "https://mzstatic.com/a.png",
            "https://is1-ssl.mzstatic.com:443/a.png",
        ).forEach { assertTrue(it, AppIconLookup.isAllowedUrl(it)) }
        listOf(
            "http://is1-ssl.mzstatic.com/a.png",
            "https://evil.com/a.png",
            "https://mzstatic.com.evil.com/a.png",
            "https://evilmzstatic.com/a.png",
            "https://notapple.com/a.png",
            "https://user@is1-ssl.mzstatic.com/a.png",
            "https://is1-ssl.mzstatic.com:8443/a.png",
            "ftp://itunes.apple.com/x",
            "file:///data/data/x",
            "javascript:alert(1)",
            "not a url",
            "",
        ).forEach { assertFalse(it, AppIconLookup.isAllowedUrl(it)) }
    }

    @Test
    fun cacheFreshnessWithInjectedClock() {
        val day = 24L * 60 * 60 * 1000
        val saved = 1_800_000_000_000L
        val clock = { offsetDays: Long -> saved + offsetDays * day }
        assertTrue(IconCachePolicy.isFresh(saved, clock(0), negative = false))
        assertTrue(IconCachePolicy.isFresh(saved, clock(29), negative = false))
        assertFalse(IconCachePolicy.isFresh(saved, clock(30), negative = false))
        assertTrue(IconCachePolicy.isFresh(saved, clock(6), negative = true))
        assertFalse(IconCachePolicy.isFresh(saved, clock(7), negative = true))
        // Clock moved backwards: refresh rather than trusting a future timestamp forever.
        assertFalse(IconCachePolicy.isFresh(saved, clock(-1), negative = false))
    }

    @Test
    fun cacheFileNameIsAStableHash() {
        val a = IconCachePolicy.fileBase("com.netflix.Netflix")
        assertEquals(64, a.length)
        assertTrue(a.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(a, IconCachePolicy.fileBase("com.netflix.Netflix"))
        assertNotEquals(a, IconCachePolicy.fileBase("com.netflix.netflix"))
        assertEquals("9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08", IconCachePolicy.fileBase("test"))
    }
}
