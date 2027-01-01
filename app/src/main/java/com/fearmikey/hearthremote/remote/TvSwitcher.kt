package com.fearmikey.hearthremote.remote

import com.fearmikey.hearthremote.tv.TvEntry
import com.fearmikey.hearthremote.tv.modelName

/** Home-card availability; CHECKING until the TV was asked for the first time. */
enum class TvAvailability { ONLINE, CHECKING, OFFLINE, NOT_SEEN }

val TvEntry.availability: TvAvailability
    get() = when {
        online -> TvAvailability.ONLINE
        checking -> TvAvailability.CHECKING
        manual -> TvAvailability.NOT_SEEN
        else -> TvAvailability.OFFLINE
    }

/**
 * One row of the remote screen's TV switcher. [subtitle] is the model line the home card shows;
 * null means "added by address" (a manual entry still named after its address).
 */
data class SwitcherItem(
    val id: String,
    val name: String,
    val subtitle: String?,
    val availability: TvAvailability,
    val paired: Boolean,
    val current: Boolean,
)

/**
 * The quick TV switcher's list: every saved TV (paired or added by address), in the same order as
 * the home screen's "Your TVs" section, with [currentId] marked rather than moved to the top. Keeping
 * home's order means a TV is always in the same spot in both lists, so muscle memory carries over
 * and the list doesn't reshuffle after every switch.
 */
fun switcherItems(entries: List<TvEntry>, currentId: String): List<SwitcherItem> =
    entries.filter { it.saved != null }.map { e ->
        SwitcherItem(
            id = e.id,
            name = e.name,
            subtitle = modelName(e.model) ?: e.model ?: if (e.manual && e.name == e.host) null else e.host,
            availability = e.availability,
            paired = e.paired,
            current = e.id == currentId,
        )
    }

/** The switcher only makes sense with somewhere else to go: hide its arrow and menu otherwise. */
fun showSwitcher(items: List<SwitcherItem>): Boolean = items.size > 1

/** What picking [item] does: nothing for the current TV, the remote for a paired one, else pairing. */
sealed interface SwitchAction {
    data object Stay : SwitchAction
    data class OpenRemote(val id: String) : SwitchAction
    data class Pair(val id: String) : SwitchAction
}

fun switchAction(item: SwitcherItem): SwitchAction = when {
    item.current -> SwitchAction.Stay
    item.paired -> SwitchAction.OpenRemote(item.id)
    else -> SwitchAction.Pair(item.id)
}
