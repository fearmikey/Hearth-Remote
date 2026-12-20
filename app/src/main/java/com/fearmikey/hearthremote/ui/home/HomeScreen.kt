package com.fearmikey.hearthremote.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.appContainer
import com.fearmikey.hearthremote.data.SavedDevice
import com.fearmikey.hearthremote.tv.DEFAULT_AIRPLAY_PORT
import com.fearmikey.hearthremote.tv.DEFAULT_COMPANION_PORT
import com.fearmikey.hearthremote.tv.TvEntry
import com.fearmikey.hearthremote.tv.modelName
import com.fearmikey.hearthremote.tv.normalizeHost
import com.fearmikey.hearthremote.tv.parsePort
import com.fearmikey.hearthremote.ui.common.EmptyState
import com.fearmikey.hearthremote.ui.common.IconBadge
import com.fearmikey.hearthremote.ui.common.NudgeCard
import com.fearmikey.hearthremote.ui.common.StatusChip
import com.fearmikey.hearthremote.ui.setup.SetupGuideDialog
import com.fearmikey.hearthremote.ui.setup.rememberLocalNetworkAccess
import com.fearmikey.hearthremote.ui.theme.StatusColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Home: saved Apple TVs plus the ones discovery sees. Tap a paired TV for its remote, an unpaired
 * one to pair. Discovery runs while this screen is started; pull down to scan again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpen: (TvEntry) -> Unit, onSettings: () -> Unit) {
    val container = LocalContext.current.appContainer
    val entries by container.entries.collectAsState()
    val settings by container.store.settings.collectAsState()
    val scanning by container.discovery.running.collectAsState()
    val access = rememberLocalNetworkAccess(onGranted = { container.discovery.restart() })

    // Android 17+: discovering without local network access opens the system's device picker
    // instead, so discovery waits for the permission (asked in the setup guide).
    val canDiscover by rememberUpdatedState(access.granted)
    LifecycleEventEffect(Lifecycle.Event.ON_START) { if (canDiscover) container.discovery.start() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { container.discovery.stop() }

    var showGuide by rememberSaveable { mutableStateOf(false) }
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var menu by rememberSaveable { mutableStateOf(false) }
    var refreshing by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // The progress bar shows only for the first seconds of a scan (it never ends otherwise and
    // keeps the screen redrawing); discovery itself keeps listening while the screen is open.
    var scanRound by remember { mutableIntStateOf(0) }
    var scanHint by remember { mutableStateOf(true) }
    LaunchedEffect(scanning, scanRound) {
        scanHint = scanning
        if (scanning) {
            delay(SCAN_HINT_MS)
            scanHint = false
        }
    }

    // First run: the guide opens by itself once.
    LaunchedEffect(settings.setupGuideShown) {
        if (!settings.setupGuideShown) showGuide = true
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
                                text = { Text(stringResource(R.string.home_scan_again)) },
                                leadingIcon = { Icon(Icons.Default.Refresh, null) },
                                onClick = { menu = false; scanRound++; container.discovery.restart() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.setup_title)) },
                                leadingIcon = { Icon(Icons.Default.Checklist, null) },
                                onClick = { menu = false; showGuide = true },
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
                onClick = { showAdd = true },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text(stringResource(R.string.home_add_by_address)) },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                scanRound++
                container.discovery.restart()
                scope.launch { delay(1200); refreshing = false }
            },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            val saved = entries.filter { it.saved != null }
            val found = entries.filter { it.saved == null }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (access.required && !access.granted && settings.setupGuideShown && !settings.setupBannerDismissed) {
                    item(key = "setup") {
                        NudgeCard(
                            icon = Icons.Default.Lan,
                            title = stringResource(R.string.setup_banner_title),
                            text = stringResource(R.string.setup_banner_body),
                            actionLabel = stringResource(R.string.setup_banner_action),
                            onAction = { showGuide = true },
                            onDismiss = { container.store.updateSettings { it.copy(setupBannerDismissed = true) } },
                        )
                    }
                }
                if (saved.isNotEmpty()) {
                    item(key = "h-saved") { SectionHeader(stringResource(R.string.home_your_tvs)) }
                    items(saved, key = { "s-" + it.id }) { e -> DeviceCard(e, onClick = { onOpen(e) }) }
                }
                if (found.isNotEmpty()) {
                    item(key = "h-found") { SectionHeader(stringResource(R.string.home_on_network)) }
                    items(found, key = { "f-" + it.id }) { e -> DeviceCard(e, onClick = { onOpen(e) }) }
                }
                if (scanHint && found.isEmpty()) {
                    item(key = "scanning") {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
                            Text(
                                stringResource(R.string.home_scanning),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
                if (entries.isEmpty()) {
                    item(key = "empty") {
                        EmptyState(
                            icon = Icons.Default.Tv,
                            title = stringResource(R.string.home_empty_title),
                            message = stringResource(R.string.home_empty_body),
                            action = {
                                OutlinedButton(onClick = { showGuide = true }) { Text(stringResource(R.string.setup_title)) }
                            },
                        )
                    }
                }
            }
        }
    }

    if (showGuide) {
        SetupGuideDialog(access) {
            showGuide = false
            if (!settings.setupGuideShown) container.store.updateSettings { it.copy(setupGuideShown = true) }
        }
    }
    if (showAdd) {
        AddByAddressDialog(
            onDismiss = { showAdd = false },
            onAdd = { device ->
                container.store.upsert(device)
                showAdd = false
                container.entry(device.id)?.let(onOpen)
            },
        )
    }
}

private const val SCAN_HINT_MS = 12_000L

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp, top = 8.dp),
    )
}

@Composable
private fun DeviceCard(e: TvEntry, onClick: () -> Unit) {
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
                    if (e.online) StatusChip(stringResource(R.string.home_online), StatusColors.ok)
                    else StatusChip(stringResource(if (e.manual) R.string.home_not_seen else R.string.home_offline), StatusColors.idle)
                    if (e.paired) StatusChip(stringResource(R.string.home_paired), MaterialTheme.colorScheme.primary)
                    else StatusChip(stringResource(R.string.home_not_paired), MaterialTheme.colorScheme.tertiary)
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Add by address, for networks where mDNS doesn't reach the TV (other VLAN / subnet). */
@Composable
private fun AddByAddressDialog(onDismiss: () -> Unit, onAdd: (SavedDevice) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var host by rememberSaveable { mutableStateOf("") }
    var cPort by rememberSaveable { mutableStateOf("") }
    var aPort by rememberSaveable { mutableStateOf("") }
    val h = normalizeHost(host)
    val cp = parsePort(cPort, DEFAULT_COMPANION_PORT)
    val ap = parsePort(aPort, DEFAULT_AIRPLAY_PORT)
    val valid = h != null && cp != null && ap != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.home_add_by_address)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.add_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = host, onValueChange = { host = it.take(253) },
                    label = { Text(stringResource(R.string.add_host)) },
                    placeholder = { Text(stringResource(R.string.add_host_placeholder)) },
                    isError = host.isNotBlank() && h == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(60) },
                    label = { Text(stringResource(R.string.add_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = cPort, onValueChange = { cPort = it.filter(Char::isDigit).take(5) },
                        label = { Text(stringResource(R.string.add_companion_port)) },
                        placeholder = { Text(DEFAULT_COMPANION_PORT.toString()) },
                        isError = cp == null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = aPort, onValueChange = { aPort = it.filter(Char::isDigit).take(5) },
                        label = { Text(stringResource(R.string.add_airplay_port)) },
                        placeholder = { Text(DEFAULT_AIRPLAY_PORT.toString()) },
                        isError = ap == null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(stringResource(R.string.add_ports_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                if (h != null && cp != null && ap != null) {
                    onAdd(
                        SavedDevice(
                            id = "manual:$h", name = name.trim().ifEmpty { h }, host = h,
                            companionPort = cp, airPlayPort = ap, manual = true,
                        )
                    )
                }
            }) { Text(stringResource(R.string.add_and_pair)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
