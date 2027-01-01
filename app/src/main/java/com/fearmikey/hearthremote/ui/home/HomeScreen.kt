package com.fearmikey.hearthremote.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.appContainer
import com.fearmikey.hearthremote.tv.TvEntry
import com.fearmikey.hearthremote.tv.modelName
import com.fearmikey.hearthremote.remote.availability
import com.fearmikey.hearthremote.ui.common.AvailabilityChip
import com.fearmikey.hearthremote.ui.common.EmptyState
import com.fearmikey.hearthremote.ui.common.IconBadge
import com.fearmikey.hearthremote.ui.common.NudgeCard
import com.fearmikey.hearthremote.ui.common.StatusChip
import com.fearmikey.hearthremote.ui.setup.showSetupBanner
import com.fearmikey.hearthremote.ui.setup.rememberLocalNetworkAccess
import kotlinx.coroutines.launch

/**
 * Home: the saved Apple TVs with their status. Tap a paired TV for its remote, an unpaired one to
 * pair; "Pair new Apple TV" opens the scan ([PairNewScreen]). Pull down to check the TVs again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpen: (TvEntry) -> Unit, onPairNew: () -> Unit, onSettings: () -> Unit, onSetupGuide: () -> Unit) {
    val container = LocalContext.current.appContainer
    val entries by container.entries.collectAsState()
    val settings by container.store.settings.collectAsState()
    val access = rememberLocalNetworkAccess()

    var menu by rememberSaveable { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun refresh() {
        if (refreshing || !access.granted) return
        refreshing = true
        scope.launch {
            try {
                container.refresh()
            } finally {
                refreshing = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.action_more_options)) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.home_refresh)) },
                                leadingIcon = { Icon(Icons.Default.Refresh, null) },
                                onClick = { menu = false; refresh() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.setup_title)) },
                                leadingIcon = { Icon(Icons.Default.Checklist, null) },
                                onClick = { menu = false; onSetupGuide() },
                            )
                        }
                    }
                    // Settings sits in the top-right corner (owner's preference), right of the overflow menu.
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, stringResource(R.string.nav_settings)) }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onPairNew,
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text(stringResource(R.string.home_pair_new)) },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = ::refresh,
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            val saved = entries.filter { it.saved != null }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (showSetupBanner(access.required, access.granted, settings.setupGuideShown, settings.setupBannerDismissed)) {
                    item(key = "setup") {
                        NudgeCard(
                            icon = Icons.Default.Lan,
                            title = stringResource(R.string.setup_banner_title),
                            text = stringResource(R.string.setup_banner_body),
                            actionLabel = stringResource(R.string.setup_banner_action),
                            onAction = onSetupGuide,
                            onDismiss = { container.store.updateSettings { it.copy(setupBannerDismissed = true) } },
                        )
                    }
                }
                if (saved.isNotEmpty()) {
                    item(key = "h-saved") { SectionHeader(stringResource(R.string.home_your_tvs)) }
                    items(saved, key = { "s-" + it.id }) { e -> DeviceCard(e, onClick = { onOpen(e) }) }
                }
                if (saved.isEmpty()) {
                    item(key = "empty") {
                        EmptyState(
                            icon = Icons.Default.Tv,
                            title = stringResource(R.string.home_empty_title),
                            message = stringResource(R.string.home_empty_body),
                            action = {
                                OutlinedButton(onClick = onSetupGuide) { Text(stringResource(R.string.setup_title)) }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp, top = 8.dp),
    )
}

@Composable
internal fun DeviceCard(e: TvEntry, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        onClick = onClick,
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(
                Icons.Default.Tv,
                size = 44.dp,
                tint = if (e.paired) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                container = if (e.paired) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(e.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    modelName(e.model) ?: e.model ?: if (e.manual && e.name == e.host) stringResource(R.string.home_added_by_address) else e.host,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AvailabilityChip(e.availability)
                    if (e.paired) StatusChip(stringResource(R.string.home_paired), MaterialTheme.colorScheme.primary)
                    else StatusChip(stringResource(R.string.home_not_paired), MaterialTheme.colorScheme.tertiary)
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
