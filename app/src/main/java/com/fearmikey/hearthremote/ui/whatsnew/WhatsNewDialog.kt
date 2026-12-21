package com.fearmikey.hearthremote.ui.whatsnew

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Celebration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.PackageInfoCompat
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.appContainer
import com.fearmikey.hearthremote.ui.common.IconBadge

/** The installed versionCode / versionName. */
fun Context.appVersion(): AppVersion {
    val info = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
    return AppVersion(
        code = info?.let { PackageInfoCompat.getLongVersionCode(it).toInt() } ?: 0,
        name = info?.versionName.orEmpty(),
    )
}

/**
 * Shows the "What's new" popup once after an update, over the home screen only ([onHome]); never
 * on a fresh install or while the first-run setup is unfinished ([WhatsNewPolicy]). Dismissing it
 * ("Got it", "See all changes", Back or a tap outside) records the version as seen.
 */
@Composable
fun WhatsNewHost(onHome: Boolean) {
    val context = LocalContext.current
    val store = context.appContainer.store
    val settings by store.settings.collectAsState()
    val version = remember(context) { context.appVersion() }
    // Resolving again (e.g. after a rotation) returns the same update until it is dismissed.
    var update by remember {
        mutableStateOf(
            WhatsNewPolicy.resolve(
                settings = store.settings.value,
                hasSavedDevices = store.devices.value.isNotEmpty(),
                current = version,
                record = { v -> store.updateSettings { WhatsNewPolicy.recorded(it, v) } },
            ),
        )
    }
    val pending = update ?: return
    if (!WhatsNewPolicy.mayShow(onHome, settings)) return
    val uri = LocalUriHandler.current
    fun dismiss() {
        store.updateSettings { WhatsNewPolicy.recorded(it, version) }
        update = null
    }
    WhatsNewDialog(
        update = pending,
        onDismiss = ::dismiss,
        onSeeAllChanges = {
            dismiss()
            runCatching { uri.openUri(WhatsNew.CHANGELOG_URL) }
        },
    )
}

/**
 * Settings › About row that reopens the current version's notes (or the newest older ones when
 * this version has none). Shows nothing when there are no notes yet.
 */
@Composable
fun WhatsNewSettingsRow(versionName: String) {
    val entry = remember(versionName) { WhatsNew.latestUpTo(versionName) } ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    // A compact row like the device rows: ListItem insets leave too little width at 360 dp.
    Row(
        Modifier
            .padding(top = 8.dp)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable { open = true }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(Icons.Filled.Celebration, size = 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.whats_new_title, entry.versionName), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.whats_new_settings_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (open) {
        WhatsNewDialog(
            update = WhatsNewUpdate(listOf(entry)),
            onDismiss = { open = false },
            onSeeAllChanges = {
                open = false
                runCatching { uri.openUri(WhatsNew.CHANGELOG_URL) }
            },
        )
    }
}

/**
 * The "What's new" dialog: the headlines of every version in [update] (newest first, grouped by
 * version when there are several), "Got it" and "See all changes" (the CHANGELOG on GitHub).
 */
@Composable
fun WhatsNewDialog(
    update: WhatsNewUpdate,
    onDismiss: () -> Unit,
    onSeeAllChanges: () -> Unit,
) {
    val grouped = update.shown.size > 1
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Celebration, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = {
            Text(
                text = if (grouped) {
                    stringResource(R.string.whats_new_title_multi)
                } else {
                    stringResource(R.string.whats_new_title, update.shown.single().versionName)
                },
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().semantics { heading() },
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                update.shown.forEach { entry ->
                    if (grouped) {
                        Text(
                            text = stringResource(R.string.whats_new_version_header, entry.versionName),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    entry.items.forEach { item -> WhatsNewRow(item) }
                }
                if (update.earlier.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            R.string.whats_new_earlier_versions,
                            update.earlier.joinToString(", "),
                            stringResource(R.string.whats_new_see_all),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.whats_new_got_it)) }
        },
        dismissButton = {
            TextButton(onClick = onSeeAllChanges) { Text(stringResource(R.string.whats_new_see_all)) }
        },
    )
}

@Composable
private fun WhatsNewRow(item: WhatsNewItem) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
        // One TalkBack stop per headline: title, then description. The icon only decorates.
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
    ) {
        IconBadge(item.icon)
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(item.title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(item.description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
