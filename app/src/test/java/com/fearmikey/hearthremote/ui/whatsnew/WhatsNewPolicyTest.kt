package com.fearmikey.hearthremote.ui.whatsnew

import com.fearmikey.hearthremote.data.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsNewPolicyTest {

    private fun decide(current: Int, lastSeen: Int?, existing: Boolean = true, hasEntry: Boolean = true) =
        WhatsNewPolicy.decide(current, lastSeen, existing, hasEntry)

    @Test
    fun freshInstall_recordsWithoutShowing() {
        assertEquals(WhatsNewDecision.RECORD_ONLY, decide(current = 2, lastSeen = null, existing = false, hasEntry = true))
        assertEquals(WhatsNewDecision.RECORD_ONLY, decide(current = 2, lastSeen = null, existing = false, hasEntry = false))
    }

    @Test
    fun updateWithEntry_shows() {
        assertEquals(WhatsNewDecision.SHOW, decide(current = 3, lastSeen = 2, hasEntry = true))
        // Skipping versions still shows.
        assertEquals(WhatsNewDecision.SHOW, decide(current = 9, lastSeen = 2, hasEntry = true))
    }

    @Test
    fun updateWithoutEntry_recordsSilently() {
        assertEquals(WhatsNewDecision.RECORD_ONLY, decide(current = 3, lastSeen = 2, hasEntry = false))
    }

    @Test
    fun updateFrom010_countsAsUpdate() {
        // 0.1.0 stored nothing, but the app was used before.
        assertEquals(WhatsNewDecision.SHOW, decide(current = 2, lastSeen = null, existing = true, hasEntry = true))
        assertEquals(WhatsNewDecision.RECORD_ONLY, decide(current = 2, lastSeen = null, existing = true, hasEntry = false))
    }

    @Test
    fun sameVersion_doesNothing() {
        assertEquals(WhatsNewDecision.NOTHING, decide(current = 2, lastSeen = 2, hasEntry = true))
        assertEquals(WhatsNewDecision.NOTHING, decide(current = 2, lastSeen = 2, existing = false, hasEntry = false))
    }

    @Test
    fun downgrade_recordsWithoutShowing() {
        assertEquals(WhatsNewDecision.RECORD_ONLY, decide(current = 2, lastSeen = 3, hasEntry = true))
        assertEquals(WhatsNewDecision.RECORD_ONLY, decide(current = 2, lastSeen = 3, hasEntry = false))
    }

    // --- 0.1.0 upgrade signal -----------------------------------------------------------------

    @Test
    fun existingInstall_fromSignalsThat010AlreadyWrites() {
        assertFalse(WhatsNewPolicy.isExistingInstall(AppSettings(), hasSavedDevices = false))
        assertTrue(WhatsNewPolicy.isExistingInstall(AppSettings(setupGuideShown = true), hasSavedDevices = false))
        assertTrue(WhatsNewPolicy.isExistingInstall(AppSettings(), hasSavedDevices = true))
    }

    @Test
    fun lastSeen_zeroAndBlankMeanNoneRecorded() {
        assertEquals(null to null, WhatsNewPolicy.lastSeen(AppSettings()))
        assertEquals(2 to "0.2.0", WhatsNewPolicy.lastSeen(AppSettings(lastSeenVersionCode = 2, lastSeenVersionName = "0.2.0")))
    }

    // --- resolve: the policy against stored settings --------------------------------------------

    private val v020 = AppVersion(2, "0.2.0")
    private val update = WhatsNewUpdate(listOf(WhatsNewEntry("0.2.0", emptyList())))

    private class Recorder {
        val calls = mutableListOf<AppVersion>()
        fun record(v: AppVersion) { calls += v }
    }

    private fun resolve(settings: AppSettings, devices: Boolean, rec: Recorder, result: WhatsNewUpdate? = update) =
        WhatsNewPolicy.resolve(settings, devices, v020, rec::record) { _, _ -> result }

    @Test
    fun resolve_freshInstall_recordsAndShowsNothing() {
        val rec = Recorder()
        assertNull(resolve(AppSettings(), devices = false, rec))
        assertEquals(listOf(v020), rec.calls)
    }

    @Test
    fun resolve_upgradeFrom010_withFinishedSetupGuide_shows_andWaitsForDismissToRecord() {
        val rec = Recorder()
        var askedWith: Pair<String?, String>? = null
        val result = WhatsNewPolicy.resolve(AppSettings(setupGuideShown = true), false, v020, rec::record) { last, current ->
            askedWith = last to current
            update
        }
        assertSame(update, result)
        assertEquals(null to "0.2.0", askedWith)
        assertEquals(emptyList<AppVersion>(), rec.calls)
    }

    @Test
    fun resolve_upgradeFrom010_withASavedTv_shows() {
        val rec = Recorder()
        assertSame(update, resolve(AppSettings(), devices = true, rec))
        assertEquals(emptyList<AppVersion>(), rec.calls)
    }

    @Test
    fun resolve_upgrade_passesTheLastSeenName() {
        val rec = Recorder()
        var asked: String? = "unset"
        val stored = AppSettings(setupGuideShown = true, lastSeenVersionCode = 1, lastSeenVersionName = "0.1.0")
        WhatsNewPolicy.resolve(stored, false, v020, rec::record) { last, _ -> asked = last; update }
        assertEquals("0.1.0", asked)
    }

    @Test
    fun resolve_upgradeToSilentVersion_recordsQuietly() {
        val rec = Recorder()
        val stored = AppSettings(setupGuideShown = true, lastSeenVersionCode = 1, lastSeenVersionName = "0.1.0")
        assertNull(resolve(stored, devices = false, rec, result = null))
        assertEquals(listOf(v020), rec.calls)
    }

    @Test
    fun resolve_sameVersion_isQuiet_andRecordsNothing() {
        val rec = Recorder()
        val stored = AppSettings(setupGuideShown = true, lastSeenVersionCode = 2, lastSeenVersionName = "0.2.0")
        assertNull(resolve(stored, devices = true, rec))
        assertEquals(emptyList<AppVersion>(), rec.calls)
    }

    @Test
    fun resolve_downgrade_recordsCurrent() {
        val rec = Recorder()
        val stored = AppSettings(setupGuideShown = true, lastSeenVersionCode = 3, lastSeenVersionName = "0.3.0")
        assertNull(resolve(stored, devices = true, rec))
        assertEquals(listOf(v020), rec.calls)
    }

    @Test
    fun resolve_afterDismissRecords_showsNoMore() {
        val rec = Recorder()
        val before = AppSettings(setupGuideShown = true)
        assertSame(update, resolve(before, devices = false, rec))
        // Showing again (e.g. after a rotation) until dismissed.
        assertSame(update, resolve(before, devices = false, rec))
        val after = WhatsNewPolicy.recorded(before, v020)
        assertEquals(2, after.lastSeenVersionCode)
        assertEquals("0.2.0", after.lastSeenVersionName)
        assertNull(resolve(after, devices = false, rec))
    }

    // --- Where it may show --------------------------------------------------------------------

    @Test
    fun mayShow_onlyOverHome_andAfterTheSetupGuide() {
        val done = AppSettings(setupGuideShown = true)
        assertTrue(WhatsNewPolicy.mayShow(onHome = true, done))
        assertFalse(WhatsNewPolicy.mayShow(onHome = false, done))
        assertFalse(WhatsNewPolicy.mayShow(onHome = true, AppSettings(setupGuideShown = false)))
    }

    // --- Skipped and silent versions ------------------------------------------------------------

    private fun fake(version: String) = WhatsNewEntry(version, emptyList())

    // 0.3.1 is a silent (fix-only) release: it has no entry.
    private val history = listOf(fake("0.10.0"), fake("0.9.0"), fake("0.5.0"), fake("0.4.0"), fake("0.3.0"), fake("0.2.0"))

    private fun since(lastSeen: String?, current: String) =
        WhatsNew.entriesSince(lastSeen, current, history).map { it.versionName }

    @Test
    fun entriesSince_listsEverySkippedVersionNewestFirst() {
        assertEquals(listOf("0.5.0", "0.4.0", "0.3.0", "0.2.0"), since("0.1.0", "0.5.0"))
        assertEquals(listOf("0.3.0"), since("0.2.0", "0.3.0"))
        // Numeric order: 0.10.0 is newer than 0.9.0.
        assertEquals(listOf("0.10.0", "0.9.0"), since("0.5.0", "0.10.0"))
    }

    @Test
    fun entriesSince_silentVersionsAreSkipped() {
        // Updating to silent 0.3.1 from 0.2.0 still shows the skipped 0.3.0.
        assertEquals(listOf("0.3.0"), since("0.2.0", "0.3.1"))
        // From 0.3.0 to silent 0.3.1: nothing.
        assertEquals(emptyList<String>(), since("0.3.0", "0.3.1"))
    }

    @Test
    fun entriesSince_unknownLastSeen_onlyTheCurrentVersion() {
        // Updates from 0.1.0, which stored no versionName.
        assertEquals(listOf("0.2.0"), since(null, "0.2.0"))
        assertEquals(listOf("0.4.0"), since(null, "0.4.0"))
        assertEquals(listOf("0.2.0"), since("garbage", "0.2.0-debug"))
        assertEquals(emptyList<String>(), since(null, "0.3.1"))
    }

    @Test
    fun entriesSince_neverIncludesNewerThanCurrent_orDowngrades() {
        assertEquals(emptyList<String>(), since("0.5.0", "0.4.0"))
        assertEquals(emptyList<String>(), since("0.4.0", "0.4.0"))
        assertEquals(emptyList<String>(), since("0.1.0", "not a version"))
    }

    @Test
    fun updateSince_capsAtTwoVersions_andNamesTheRest() {
        val update = WhatsNew.updateSince("0.1.0", "0.5.0", entries = history)!!
        assertEquals(listOf("0.5.0", "0.4.0"), update.shown.map { it.versionName })
        assertEquals(listOf("0.3.0", "0.2.0"), update.earlier)
    }

    @Test
    fun updateSince_singleVersion_andNothingToShow() {
        val update = WhatsNew.updateSince("0.4.0", "0.5.0", entries = history)!!
        assertEquals(listOf("0.5.0"), update.shown.map { it.versionName })
        assertEquals(emptyList<String>(), update.earlier)
        assertNull(WhatsNew.updateSince("0.3.0", "0.3.1", entries = history))
    }

    @Test
    fun latestUpTo_picksNewestEntryAtOrBelowTheVersion() {
        assertEquals("0.3.0", WhatsNew.latestUpTo("0.3.1", history)?.versionName)
        assertEquals("0.10.0", WhatsNew.latestUpTo("0.10.2", history)?.versionName)
        assertNull(WhatsNew.latestUpTo("0.1.0", history))
        assertNull(WhatsNew.latestUpTo("not a version", history))
    }

    @Test
    fun silentLookup_ignoresBuildSuffixes() {
        assertTrue(WhatsNew.isSilent("0.1.0"))
        assertTrue(WhatsNew.isSilent("0.1.0-debug"))
        assertFalse(WhatsNew.isSilent("0.0.1"))
        assertNull(WhatsNew.entryFor("0.0.1"))
    }

    @Test
    fun finishingSetupOnAFreshInstallShowsNoPopup() {
        val done = WhatsNewPolicy.setupFinished(AppSettings(), hasSavedDevices = false, version = v020)
        assertTrue(done.setupGuideShown)
        assertEquals(2, done.lastSeenVersionCode)
        // An update that still has the guide open keeps its popup.
        assertEquals(1, WhatsNewPolicy.setupFinished(AppSettings(lastSeenVersionCode = 1), false, v020).lastSeenVersionCode)
        assertEquals(0, WhatsNewPolicy.setupFinished(AppSettings(), true, v020).lastSeenVersionCode)
    }
}
