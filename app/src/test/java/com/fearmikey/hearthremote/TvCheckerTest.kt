package com.fearmikey.hearthremote

import com.fearmikey.hearthremote.core.api.AppleTv
import com.fearmikey.hearthremote.core.api.ServiceRecord
import com.fearmikey.hearthremote.data.SavedDevice
import com.fearmikey.hearthremote.tv.TYPE_AIRPLAY
import com.fearmikey.hearthremote.tv.TYPE_COMPANION
import com.fearmikey.hearthremote.tv.TvCheck
import com.fearmikey.hearthremote.tv.TvChecker
import com.fearmikey.hearthremote.tv.buildDeviceList
import com.fearmikey.hearthremote.tv.combineRecords
import com.fearmikey.hearthremote.tv.learnedAddresses
import com.fearmikey.hearthremote.tv.mergeRecordsSafely
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvCheckerTest {
    private val id = "AA:BB:CC:DD:EE:FF"
    // Paired when the TV's Companion port was 54547; it is 49153 now.
    private val saved = SavedDevice(id, "Wall Art", "192.168.1.52", 54547, 7000, "AppleTV11,1", companionCredentials = "c")

    private fun services(name: String, host: String, deviceId: String, model: String = "AppleTV11,1", port: Int = 49153) = listOf(
        ServiceRecord(TYPE_COMPANION, name, host, port, mapOf("rpMd" to model)),
        ServiceRecord(TYPE_AIRPLAY, name, host, 7000, mapOf("deviceid" to deviceId, "model" to model)),
    )

    private fun entries(checks: Map<String, TvCheck>, found: List<ServiceRecord> = emptyList()) =
        buildDeviceList(listOf(saved), mergeRecordsSafely(combineRecords(found, checks)), checks)

    @Test
    fun tvMissedByDiscoveryIsOnlineWithItsCurrentPort() = runBlocking {
        val checker = TvChecker(query = { services("Wall Art", it, id) }, portOpen = { _, _ -> false })
        assertTrue(entries(checker.checks.value).single().checking)
        checker.checkAll(listOf(saved))
        val e = entries(checker.checks.value).single()
        assertTrue(e.online && !e.checking)
        assertEquals(49153, e.companionPort)
        val learned = learnedAddresses(listOf(saved), mergeRecordsSafely(combineRecords(emptyList(), checker.checks.value)))
        assertEquals(listOf(saved.copy(companionPort = 49153)), learned)
    }

    @Test
    fun openPortIsEnoughWhenTheQueryIsDropped() = runBlocking {
        val checker = TvChecker(query = { emptyList() }, portOpen = { _, port -> port == 7000 })
        checker.checkAll(listOf(saved))
        assertTrue(entries(checker.checks.value).single().online)
    }

    @Test
    fun offlineOnlyAfterTwoMissesInARow() = runBlocking {
        var up = true
        val checker = TvChecker(query = { if (up) services("Wall Art", it, id) else emptyList() }, portOpen = { _, _ -> false })
        checker.checkAll(listOf(saved))
        up = false
        checker.checkAll(listOf(saved))
        assertTrue(entries(checker.checks.value).single().online)
        checker.checkAll(listOf(saved))
        val e = entries(checker.checks.value).single()
        assertFalse(e.online || e.checking)
        up = true
        checker.checkAll(listOf(saved))
        assertTrue(entries(checker.checks.value).single().online)
    }

    @Test
    fun anotherDeviceAtTheOldAddressIsNotTheTv() = runBlocking {
        for (other in listOf(services("iMac", "x", "11:11:11:11:11:11", "iMac21,1"), services("Bedroom", "x", "22:22:22:22:22:22"))) {
            val checker = TvChecker(query = { host -> other.map { it.copy(host = host) } }, portOpen = { _, _ -> true })
            checker.checkAll(listOf(saved))
            assertFalse(entries(checker.checks.value).single().online)
        }
    }

    @Test
    fun directAnswerReplacesAnOlderMulticastRecord() {
        val checks = mapOf(id to TvCheck(true, services("Wall Art", "192.168.1.52", id, port = 49153)))
        val stale = services("Wall Art", "192.168.1.10", id, port = 54547)
        val e = entries(checks, stale).single()
        assertEquals("192.168.1.52" to 49153, e.host to e.companionPort)
    }

    @Test
    fun savedTvsThatSwappedAddressesKeepTheirIdentity() {
        val a = saved.copy(id = "A", name = "A", host = "h1")
        val b = saved.copy(id = "B", name = "B", host = "h2")
        val found = listOf(AppleTv("B", "B", "h1", 49153, 7000, "AppleTV6,2"), AppleTv("A", "A", "h2", 49153, 7000, "AppleTV11,1"))
        assertEquals(mapOf("A" to "h2", "B" to "h1"), buildDeviceList(listOf(a, b), found).associate { it.id to it.host })
        assertEquals(mapOf("A" to "h2", "B" to "h1"), learnedAddresses(listOf(a, b), found).associate { it.id to it.host })
    }

    @Test
    fun addressMatchAloneIsNotStoredExceptForATypedAddress() {
        val found = listOf(AppleTv("other", "Kitchen", saved.host, 50000, 7000, "AppleTV14,1"))
        assertTrue(learnedAddresses(listOf(saved), found).isEmpty())
        val manual = SavedDevice("manual:${saved.host}", "My TV", saved.host, 49153, 7000, manual = true)
        assertEquals(50000, learnedAddresses(listOf(manual), found).single().companionPort)
    }
}
