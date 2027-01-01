package com.fearmikey.hearthremote.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.appContainer
import com.fearmikey.hearthremote.data.SavedDevice
import com.fearmikey.hearthremote.tv.DEFAULT_AIRPLAY_PORT
import com.fearmikey.hearthremote.tv.DEFAULT_COMPANION_PORT
import com.fearmikey.hearthremote.tv.TvEntry
import com.fearmikey.hearthremote.tv.normalizeHost
import com.fearmikey.hearthremote.tv.parsePort
import com.fearmikey.hearthremote.ui.setup.rememberLocalNetworkAccess
import kotlinx.coroutines.delay
import androidx.compose.material.icons.automirrored.filled.ArrowBack

/**
 * Pair a new Apple TV: scans while open and lists the TVs that aren't saved yet (tap to pair), with
 * Add by address for networks where discovery can't see the TV.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairNewScreen(onPair: (TvEntry) -> Unit, onBack: () -> Unit, onSetupGuide: () -> Unit) {
    val container = LocalContext.current.appContainer
    val entries by container.entries.collectAsState()
    val access = rememberLocalNetworkAccess()
    val found = entries.filter { it.saved == null }

    var showAdd by rememberSaveable { mutableStateOf(false) }
    // The bar shows for the first seconds of a scan; the app keeps listening after that.
    var scanRound by remember { mutableIntStateOf(0) }
    var scanning by remember { mutableStateOf(true) }
    LaunchedEffect(scanRound, access.granted) {
        scanning = access.granted
        if (access.granted) {
            container.discovery.restart()
            delay(SCAN_MS)
            scanning = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.home_pair_new)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back)) }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!access.granted) {
                item(key = "access") {
                    PairText(stringResource(R.string.setup_banner_body))
                    OutlinedButton(onClick = onSetupGuide, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text(stringResource(R.string.setup_banner_action))
                    }
                }
            } else {
                item(key = "scan") {
                    PairText(stringResource(if (scanning) R.string.home_scanning else if (found.isEmpty()) R.string.pair_new_none else R.string.pair_new_pick))
                    if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 8.dp))
                }
            }
            if (found.isNotEmpty()) {
                item(key = "h-found") { SectionHeader(stringResource(R.string.home_on_network)) }
                items(found, key = { it.id }) { e -> DeviceCard(e, onClick = { onPair(e) }) }
            }
            item(key = "actions") {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showAdd = true }) { Text(stringResource(R.string.home_add_by_address)) }
                    if (access.granted && !scanning) TextButton(onClick = { scanRound++ }) { Text(stringResource(R.string.home_scan_again)) }
                }
            }
        }
    }

    if (showAdd) {
        AddByAddressDialog(
            onDismiss = { showAdd = false },
            onAdd = { device ->
                container.store.upsert(device)
                showAdd = false
                container.entry(device.id)?.let(onPair)
            },
        )
    }
}

private const val SCAN_MS = 12_000L

@Composable
private fun PairText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
    )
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
