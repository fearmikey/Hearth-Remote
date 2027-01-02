package com.fearmikey.hearthremote.ui.whatsnew

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.ui.graphics.vector.ImageVector
import com.fearmikey.hearthremote.R

/** One headline in the "What's new" dialog. */
data class WhatsNewItem(
    val icon: ImageVector,
    @param:StringRes val title: Int,
    @param:StringRes val description: Int,
)

/** The curated headlines for one release, keyed by its versionName (e.g. "0.2.0"). */
data class WhatsNewEntry(
    val versionName: String,
    val items: List<WhatsNewItem>,
)

/**
 * What one "What's new" popup shows: [shown] (newest first, at most [WhatsNew.MAX_VERSIONS_SHOWN]
 * versions) plus the names of [earlier] skipped versions, which only get a pointer to "See all changes".
 */
data class WhatsNewUpdate(
    val shown: List<WhatsNewEntry>,
    val earlier: List<String> = emptyList(),
) {
    init {
        require(shown.isNotEmpty()) { "a What's new popup needs at least one entry" }
    }
}

/**
 * Curated "What's new" entries, shown once after an update (see [WhatsNewPolicy]). Users who
 * skipped versions see every entry newer than the version they last opened, newest first, capped
 * at [MAX_VERSIONS_SHOWN] versions.
 *
 * Every release needs an entry here or must be listed in [silent]: WhatsNewEntriesTest and
 * scripts/build-release.sh (via scripts/check-whatsnew.sh) refuse a release without one. Generate it
 * from the CHANGELOG with `scripts/whatsnew_from_changelog.py X.Y.Z` (AGENTS.md, RELEASE WORKFLOW).
 * The script rewrites the block between `// whatsnew:begin X.Y.Z` and `// whatsnew:end X.Y.Z` plus
 * the matching block in values/strings_whatsnew.xml, so keep the markers and keep the list newest first.
 */
object WhatsNew {

    /** "See all changes": the full CHANGELOG on GitHub (opens in the browser; the app itself stays LAN only). */
    const val CHANGELOG_URL = "https://github.com/fearmikey/Hearth-Remote/blob/master/CHANGELOG.md"

    /** A popup lists at most this many versions; older skipped ones are only named. */
    const val MAX_VERSIONS_SHOWN = 2

    val entries: List<WhatsNewEntry> = listOf(
        // whatsnew:begin 0.2.3
        WhatsNewEntry(
            versionName = "0.2.3",
            items = listOf(
                WhatsNewItem(Icons.Filled.TouchApp, R.string.whats_new_023_reliable_title, R.string.whats_new_023_reliable_desc),
            ),
        ),
        // whatsnew:end 0.2.3
        // whatsnew:begin 0.2.2
        WhatsNewEntry(
            versionName = "0.2.2",
            items = listOf(
                WhatsNewItem(Icons.Filled.TouchApp, R.string.whats_new_022_steadier_title, R.string.whats_new_022_steadier_desc),
                WhatsNewItem(Icons.Filled.Add, R.string.whats_new_022_pair_title, R.string.whats_new_022_pair_desc),
            ),
        ),
        // whatsnew:end 0.2.2
        // whatsnew:begin 0.2.0
        WhatsNewEntry(
            versionName = "0.2.0",
            items = listOf(
                WhatsNewItem(Icons.Filled.NotificationsActive, R.string.whats_new_020_remote_title, R.string.whats_new_020_remote_desc),
                WhatsNewItem(Icons.Filled.Widgets, R.string.whats_new_020_home_title, R.string.whats_new_020_home_desc),
                WhatsNewItem(Icons.Filled.Dashboard, R.string.whats_new_020_quick_title, R.string.whats_new_020_quick_desc),
                WhatsNewItem(Icons.Filled.Star, R.string.whats_new_020_favorite_title, R.string.whats_new_020_favorite_desc),
                WhatsNewItem(Icons.Filled.SwapHoriz, R.string.whats_new_020_quick_tv_title, R.string.whats_new_020_quick_tv_desc),
                WhatsNewItem(Icons.Filled.Apps, R.string.whats_new_020_icons_title, R.string.whats_new_020_icons_desc),
            ),
        ),
        // whatsnew:end 0.2.0
    )

    /**
     * Releases that deliberately ship without a popup (e.g. a fix-only patch release), one quoted
     * versionName per line. Listing a version satisfies the release guard; users updating to it see
     * nothing new, and a skipped version with an entry still shows on the next update that has one.
     * 0.1.0 is the first release: nobody updates to it.
     */
    val silent: Set<String> = setOf(
        // whatsnew:silent (scripts/whatsnew_from_changelog.py X.Y.Z --silent adds lines here)
        "0.1.0",
        "0.2.1",
    )

    /** The entry for [versionName], ignoring any suffix such as "-debug" or " (beta)". */
    fun entryFor(versionName: String): WhatsNewEntry? {
        val bare = bare(versionName)
        return entries.firstOrNull { it.versionName == bare }
    }

    /** Whether [versionName] (suffixes ignored) is listed in [silent]. */
    fun isSilent(versionName: String): Boolean = bare(versionName) in silent

    /**
     * Every entry newer than [lastSeenVersionName] and not newer than [currentVersionName], newest
     * first. Without a last-seen name (an update from 0.1.0, which didn't record one) only the
     * current version's own entry counts.
     */
    fun entriesSince(
        lastSeenVersionName: String?,
        currentVersionName: String,
        entries: List<WhatsNewEntry> = this.entries,
    ): List<WhatsNewEntry> {
        val current = parseVersion(currentVersionName) ?: return emptyList()
        val lastSeen = lastSeenVersionName?.let(::parseVersion)
            ?: return listOfNotNull(entries.firstOrNull { it.versionName == bare(currentVersionName) })
        return entries
            .mapNotNull { entry -> parseVersion(entry.versionName)?.let { entry to it } }
            .filter { (_, version) -> compareVersions(version, lastSeen) > 0 && compareVersions(version, current) <= 0 }
            .sortedWith { a, b -> compareVersions(b.second, a.second) }
            .map { it.first }
    }

    /** [entriesSince], capped at [maxVersions] for the popup; `null` when there is nothing to show. */
    fun updateSince(
        lastSeenVersionName: String?,
        currentVersionName: String,
        maxVersions: Int = MAX_VERSIONS_SHOWN,
        entries: List<WhatsNewEntry> = this.entries,
    ): WhatsNewUpdate? {
        val all = entriesSince(lastSeenVersionName, currentVersionName, entries)
        if (all.isEmpty()) return null
        return WhatsNewUpdate(
            shown = all.take(maxVersions),
            earlier = all.drop(maxVersions).map { it.versionName },
        )
    }

    /**
     * The newest entry for [versionName] or an older version, for Settings: a release without its
     * own entry still lets the user reopen the last one.
     */
    fun latestUpTo(versionName: String, entries: List<WhatsNewEntry> = this.entries): WhatsNewEntry? {
        val current = parseVersion(versionName) ?: return null
        return entries
            .mapNotNull { entry -> parseVersion(entry.versionName)?.let { entry to it } }
            .filter { (_, version) -> compareVersions(version, current) <= 0 }
            .maxWithOrNull { a, b -> compareVersions(a.second, b.second) }
            ?.first
    }

    private fun bare(versionName: String) = versionName.trim().substringBefore('-').substringBefore(' ')

    private fun parseVersion(versionName: String): List<Int>? =
        bare(versionName).split('.').map { it.toIntOrNull() ?: return null }

    /** Numeric comparison of dotted versions ("0.10.0" > "0.9.0"); `null` if either isn't one. */
    internal fun compareVersions(a: String, b: String): Int? {
        val pa = parseVersion(a) ?: return null
        val pb = parseVersion(b) ?: return null
        return compareVersions(pa, pb)
    }

    private fun compareVersions(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val diff = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }
}
