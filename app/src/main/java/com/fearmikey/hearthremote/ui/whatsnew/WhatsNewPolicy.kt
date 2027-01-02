package com.fearmikey.hearthremote.ui.whatsnew

import com.fearmikey.hearthremote.data.AppSettings

/** The running app's version, as the policy compares and stores it. */
data class AppVersion(val code: Int, val name: String)

/** What to do about the "What's new" dialog on this app start. */
enum class WhatsNewDecision {
    /** Show the entries since the last seen version; record the version once the user dismisses it. */
    SHOW,

    /** Don't show anything, just record the current version now. */
    RECORD_ONLY,

    /** The current version is already recorded. */
    NOTHING,
}

/**
 * When the "What's new" popup appears: once after an update, never on a fresh install. Pure logic
 * (unit tested); [WhatsNewHost] wires it to the settings store and the home screen.
 */
object WhatsNewPolicy {

    /**
     * @param lastSeenVersionCode the stored versionCode, `null` when nothing is stored yet (a fresh
     *   install, or an update from 0.1.0, which predates this feature).
     * @param isExistingInstall whether the app was already in use before this start (see
     *   [isExistingInstall]). Tells an update from 0.1.0 apart from a fresh install.
     * @param hasEntry whether [WhatsNew] has at least one entry newer than the last seen version
     *   and not newer than the current one.
     */
    fun decide(
        currentVersionCode: Int,
        lastSeenVersionCode: Int?,
        isExistingInstall: Boolean,
        hasEntry: Boolean,
    ): WhatsNewDecision = when {
        lastSeenVersionCode == currentVersionCode -> WhatsNewDecision.NOTHING
        lastSeenVersionCode == null && !isExistingInstall -> WhatsNewDecision.RECORD_ONLY
        lastSeenVersionCode != null && lastSeenVersionCode > currentVersionCode -> WhatsNewDecision.RECORD_ONLY
        hasEntry -> WhatsNewDecision.SHOW
        else -> WhatsNewDecision.RECORD_ONLY
    }

    /**
     * 0.1.0 stored no last-seen version, so a missing one alone can't tell an update from a fresh
     * install. Either signal 0.1.0 already writes means the app was used before: the first-run
     * setup guide was closed, or an Apple TV was saved.
     */
    fun isExistingInstall(settings: AppSettings, hasSavedDevices: Boolean): Boolean =
        settings.setupGuideShown || hasSavedDevices

    /** The stored last-seen version (0 / "" = none recorded). */
    fun lastSeen(settings: AppSettings): Pair<Int?, String?> =
        settings.lastSeenVersionCode.takeIf { it > 0 } to settings.lastSeenVersionName.takeIf { it.isNotBlank() }

    /**
     * Reads the stored state, applies [decide] and records the version right away (via [record])
     * unless the dialog should be shown. Returns what to show (every skipped version's entries,
     * capped), or `null`. Calling it again before the dialog is dismissed returns the same update.
     */
    fun resolve(
        settings: AppSettings,
        hasSavedDevices: Boolean,
        current: AppVersion,
        record: (AppVersion) -> Unit,
        updateFor: (lastSeenVersionName: String?, currentVersionName: String) -> WhatsNewUpdate? =
            { lastSeen, currentName -> WhatsNew.updateSince(lastSeen, currentName) },
    ): WhatsNewUpdate? {
        val (lastSeenCode, lastSeenName) = lastSeen(settings)
        if (lastSeenCode == current.code) return null
        val update = updateFor(lastSeenName, current.name)
        val decision = decide(
            currentVersionCode = current.code,
            lastSeenVersionCode = lastSeenCode,
            isExistingInstall = isExistingInstall(settings, hasSavedDevices),
            hasEntry = update != null,
        )
        return when (decision) {
            WhatsNewDecision.SHOW -> update
            WhatsNewDecision.RECORD_ONLY -> {
                record(current)
                null
            }
            WhatsNewDecision.NOTHING -> null
        }
    }

    /**
     * The popup only covers the home screen, and never while the first-run setup is still to be
     * finished (that guide opens over home by itself until it was closed once).
     */
    fun mayShow(onHome: Boolean, settings: AppSettings): Boolean = onHome && settings.setupGuideShown

    /** [settings] with [version] stored as seen (code for same/downgrade checks, name for the skipped-version range). */
    fun recorded(settings: AppSettings, version: AppVersion): AppSettings =
        settings.copy(lastSeenVersionCode = version.code, lastSeenVersionName = version.name)

    /**
     * The first-run guide was finished. Without a saved TV or a stored version this is a fresh install:
     * record [version] now, or the closed guide would make it look like an update ([isExistingInstall]).
     */
    fun setupFinished(settings: AppSettings, hasSavedDevices: Boolean, version: AppVersion): AppSettings {
        val fresh = lastSeen(settings).first == null && !isExistingInstall(settings, hasSavedDevices)
        return (if (fresh) recorded(settings, version) else settings).copy(setupGuideShown = true)
    }
}
