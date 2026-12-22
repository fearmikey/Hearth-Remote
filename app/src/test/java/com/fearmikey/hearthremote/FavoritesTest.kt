package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.data.FavoriteApp
import com.fearmikey.hearthremote.data.Favorites
import com.fearmikey.hearthremote.data.FavoritesCodec
import com.fearmikey.hearthremote.data.PinResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoritesTest {
    private fun app(n: Int) = FavoriteApp("com.example.app$n", "App $n")
    private val six = (1..6).map(::app)

    @Test
    fun codecRoundTripKeepsOrderAndSeparators() {
        val list = listOf(
            FavoriteApp("com.netflix.Netflix", "Netflix"),
            FavoriteApp("com.example.odd", "Pipes | commas, 100% & ünïcödé 📺"),
            FavoriteApp("com.apple.TVWatchList", "TV"),
        )
        assertEquals(list, FavoritesCodec.decode(FavoritesCodec.encode(list)))
        assertEquals(emptyList<FavoriteApp>(), FavoritesCodec.decode(FavoritesCodec.encode(emptyList())))
    }

    @Test
    fun codecIgnoresMalformedValues() {
        assertEquals(emptyList<FavoriteApp>(), FavoritesCodec.decode(null))
        assertEquals(emptyList<FavoriteApp>(), FavoritesCodec.decode(""))
        assertEquals(emptyList<FavoriteApp>(), FavoritesCodec.decode("v9|a,b"))
        assertEquals(emptyList<FavoriteApp>(), FavoritesCodec.decode("garbage"))
        // Bad entries are skipped, good ones kept in order; a blank name falls back to the id.
        val raw = "v1|com.a,A|nocomma|,emptyid|com.b,B,extra|com.c,%ZZ|com.a,Dup|com.d,|com.e,E"
        assertEquals(
            listOf(FavoriteApp("com.a", "A"), FavoriteApp("com.c", "com.c"), FavoriteApp("com.d", "com.d"), FavoriteApp("com.e", "E")),
            FavoritesCodec.decode(raw),
        )
    }

    @Test
    fun codecCapsAtMax() {
        val raw = "v1|" + (1..9).joinToString("|") { "com.example.app$it,App%20$it" }
        assertEquals(six, FavoritesCodec.decode(raw))
        assertEquals(six, FavoritesCodec.decode(FavoritesCodec.encode((1..9).map(::app))))
    }

    @Test
    fun decodeAllPicksFavoriteKeysOnly() {
        val values = mapOf(
            FavoritesCodec.key("tv1") to FavoritesCodec.encode(listOf(app(1), app(2))),
            FavoritesCodec.key("tv2") to "broken",
            FavoritesCodec.key("tv3") to 42,
            "favorites:" to FavoritesCodec.encode(listOf(app(3))),
            "device:tv1" to "v1|whatever",
            "setting.haptics" to true,
        )
        assertEquals(mapOf("tv1" to listOf(app(1), app(2))), FavoritesCodec.decodeAll(values))
    }

    @Test
    fun pinAppendsInPinOrderUpToMax() {
        var list = emptyList<FavoriteApp>()
        for (a in six) {
            val r = Favorites.pin(list, a)
            assertTrue(r is PinResult.Pinned)
            list = (r as PinResult.Pinned).list
        }
        assertEquals(six, list)
        assertEquals(PinResult.Full, Favorites.pin(list, app(7)))
        assertEquals(PinResult.AlreadyPinned, Favorites.pin(list, app(3)))
        assertEquals(PinResult.AlreadyPinned, Favorites.pin(listOf(app(1)), app(1).copy(name = "Other name")))
    }

    @Test
    fun unpinAndReplace() {
        assertEquals(six - app(2), Favorites.unpin(six, app(2).bundleId))
        assertEquals(six, Favorites.unpin(six, "com.not.pinned"))
        // The replacement is the newest pin, so it goes to the end.
        assertEquals(six - app(1) + app(7), Favorites.replace(six, app(1).bundleId, app(7)))
        assertEquals(Favorites.MAX, Favorites.replace(six, "com.not.pinned", app(7)).size)
    }

    @Test
    fun refreshNamesKeepsOrderAndIgnoresBlanks() {
        val list = listOf(app(1), app(2), app(3))
        val next = Favorites.refreshNames(list, mapOf(app(2).bundleId to "Renamed", app(3).bundleId to " ", "com.other" to "X"))
        assertEquals(listOf(app(1), app(2).copy(name = "Renamed"), app(3)), next)
    }
}
