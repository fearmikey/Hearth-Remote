package com.fearmikey.hearthremote.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.appContainer
import com.fearmikey.hearthremote.apps.AppIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.fearmikey.hearthremote.data.SavedDevice
import com.fearmikey.hearthremote.data.SwipeMode
import com.fearmikey.hearthremote.data.TouchSensitivity
import com.fearmikey.hearthremote.data.ThemeMode
import com.fearmikey.hearthremote.tv.Simulators
import com.fearmikey.hearthremote.tv.modelName
import com.fearmikey.hearthremote.ui.common.ConfirmDialog
import com.fearmikey.hearthremote.ui.common.IconBadge
import com.fearmikey.hearthremote.ui.common.SectionCard
import com.fearmikey.hearthremote.ui.common.SettingSwitch
import com.fearmikey.hearthremote.ui.common.TextInputDialog
import com.fearmikey.hearthremote.ui.setup.rememberNotificationAccess
import com.fearmikey.hearthremote.ui.theme.supportsDynamicColor
import com.fearmikey.hearthremote.ui.whatsnew.WhatsNewSettingsRow

const val SOURCE_URL = "https://github.com/fearmikey/Hearth-Remote"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onPairNowPlaying: (String) -> Unit) {
    val context = LocalContext.current
    val store = context.appContainer.store
    val settings by store.settings.collectAsState()
    val devices by store.devices.collectAsState()
    val version = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var forgetting by rememberSaveable { mutableStateOf<String?>(null) }
    val notifications = rememberNotificationAccess()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back)) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(stringResource(R.string.settings_appearance), icon = Icons.Default.Palette) {
                Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val modes = listOf(
                    Triple(ThemeMode.SYSTEM, R.string.settings_theme_system, Icons.Default.BrightnessAuto),
                    Triple(ThemeMode.LIGHT, R.string.settings_theme_light, Icons.Default.LightMode),
                    Triple(ThemeMode.DARK, R.string.settings_theme_dark, Icons.Default.DarkMode),
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
                    modes.forEachIndexed { i, (mode, label, icon) ->
                        SegmentedButton(
                            selected = settings.themeMode == mode,
                            onClick = { store.updateSettings { it.copy(themeMode = mode) } },
                            shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                            icon = { SegmentedButtonDefaults.Icon(settings.themeMode == mode) { Icon(icon, null, Modifier.size(SegmentedButtonDefaults.IconSize)) } },
                            label = { Text(stringResource(label), maxLines = 1) },
                        )
                    }
                }
                if (supportsDynamicColor) {
                    SettingSwitch(
                        stringResource(R.string.settings_dynamic_color),
                        stringResource(R.string.settings_dynamic_color_desc),
                        settings.dynamicColor,
                    ) { v -> store.updateSettings { it.copy(dynamicColor = v) } }
                }
                SettingSwitch(
                    stringResource(R.string.settings_pure_black),
                    stringResource(R.string.settings_pure_black_desc),
                    settings.pureBlack,
                    enabled = settings.themeMode != ThemeMode.LIGHT,
                ) { v -> store.updateSettings { it.copy(pureBlack = v) } }
            }

            SectionCard(stringResource(R.string.settings_remote), icon = Icons.Default.SettingsRemote) {
                SettingSwitch(stringResource(R.string.settings_haptics), stringResource(R.string.settings_haptics_desc), settings.haptics) { v ->
                    store.updateSettings { it.copy(haptics = v) }
                }
                SettingSwitch(stringResource(R.string.settings_volume_keys), stringResource(R.string.settings_volume_keys_desc), settings.volumeKeys) { v ->
                    store.updateSettings { it.copy(volumeKeys = v) }
                }
                SettingSwitch(stringResource(R.string.settings_keep_screen_on), stringResource(R.string.settings_keep_screen_on_desc), settings.keepScreenOn) { v ->
                    store.updateSettings { it.copy(keepScreenOn = v) }
                }
                SettingSwitch(
                    stringResource(R.string.settings_notification_remote),
                    stringResource(R.string.settings_notification_remote_desc),
                    settings.notificationRemote,
                ) { v ->
                    store.updateSettings { it.copy(notificationRemote = v) }
                    if (v && !notifications.granted) notifications.request()
                }
                if (settings.notificationRemote && !notifications.granted) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.settings_notification_remote_blocked),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = notifications.request) { Text(stringResource(R.string.settings_notification_remote_allow)) }
                    }
                }
                Text(
                    stringResource(R.string.settings_swipe_mode),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                val swipes = listOf(SwipeMode.TOUCH to R.string.settings_swipe_touch, SwipeMode.ARROWS to R.string.settings_swipe_arrows)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    swipes.forEachIndexed { i, (mode, label) ->
                        SegmentedButton(
                            selected = settings.swipeMode == mode,
                            onClick = { store.updateSettings { it.copy(swipeMode = mode) } },
                            shape = SegmentedButtonDefaults.itemShape(i, swipes.size),
                            label = { Text(stringResource(label), maxLines = 1) },
                        )
                    }
                }
                Text(
                    stringResource(if (settings.swipeMode == SwipeMode.TOUCH) R.string.settings_swipe_touch_desc else R.string.settings_swipe_arrows_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                )
                if (settings.swipeMode == SwipeMode.TOUCH) {
                    Text(
                        stringResource(R.string.settings_touch_sensitivity),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    val levels = listOf(
                        TouchSensitivity.LOW to R.string.settings_touch_low,
                        TouchSensitivity.MEDIUM to R.string.settings_touch_medium,
                        TouchSensitivity.HIGH to R.string.settings_touch_high,
                        TouchSensitivity.MAX to R.string.settings_touch_max,
                    )
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        levels.forEachIndexed { i, (level, label) ->
                            SegmentedButton(
                                selected = settings.touchSensitivity == level,
                                onClick = { store.updateSettings { it.copy(touchSensitivity = level) } },
                                shape = SegmentedButtonDefaults.itemShape(i, levels.size),
                                label = { Text(stringResource(label), maxLines = 1) },
                            )
                        }
                    }
                    Text(
                        stringResource(R.string.settings_touch_sensitivity_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                    )
                }
            }

            SectionCard(stringResource(R.string.settings_apps), icon = Icons.Default.Apps) {
                SettingSwitch(stringResource(R.string.settings_app_icons), stringResource(R.string.settings_app_icons_desc), settings.appIcons) { v ->
                    store.updateSettings { it.copy(appIcons = v) }
                    // Off: forget everything that was downloaded.
                    if (!v) context.appContainer.appScope.launch(Dispatchers.IO) { AppIcons.clear(context) }
                }
            }

            SectionCard(stringResource(R.string.settings_devices), icon = Icons.Default.Tv) {
                if (devices.isEmpty()) {
                    Text(stringResource(R.string.settings_no_devices), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                devices.forEach { d ->
                    DeviceRow(
                        d,
                        onRename = { renaming = d.id },
                        onPairNowPlaying = { onPairNowPlaying(d.id) },
                        onForget = { forgetting = d.id },
                    )
                }
            }

            // Debug builds only: the release Simulators returns null, so this is never shown there.
            if (remember { Simulators.demoDevice() } != null) {
                SectionCard(stringResource(R.string.settings_debug), icon = Icons.Default.BugReport) {
                    SettingSwitch(stringResource(R.string.settings_demo_device), stringResource(R.string.settings_demo_device_desc), settings.showDemoDevice) { v ->
                        store.updateSettings { it.copy(showDemoDevice = v) }
                    }
                }
            }

            SectionCard(stringResource(R.string.settings_about), icon = Icons.Default.Info) {
                val uri = LocalUriHandler.current
                Text(stringResource(R.string.settings_about_version, version), style = MaterialTheme.typography.titleSmall)
                WhatsNewSettingsRow(version)
                Text(
                    stringResource(R.string.settings_about_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Text(
                    stringResource(R.string.settings_about_license),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Text(
                    stringResource(R.string.settings_about_not_affiliated),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Text(
                    stringResource(R.string.settings_about_source),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .clip(MaterialTheme.shapes.small)
                        .clickable { runCatching { uri.openUri(SOURCE_URL) } }
                        .padding(vertical = 6.dp),
                )
            }
        }
    }

    renaming?.let { id ->
        val d = devices.firstOrNull { it.id == id }
        if (d == null) renaming = null else TextInputDialog(
            title = stringResource(R.string.settings_rename_title),
            label = stringResource(R.string.settings_rename_label),
            initial = d.displayName,
            onConfirm = { name -> store.update(id) { it.copy(customName = name.takeIf { n -> n != it.name }) } },
            onDismiss = { renaming = null },
        )
    }
    forgetting?.let { id ->
        val d = devices.firstOrNull { it.id == id }
        if (d == null) forgetting = null else ConfirmDialog(
            title = stringResource(R.string.settings_forget_title, d.displayName),
            text = stringResource(R.string.settings_forget_text),
            confirmLabel = stringResource(R.string.settings_forget),
            onConfirm = { store.forget(id) },
            onDismiss = { forgetting = null },
            icon = Icons.Default.Delete,
            destructive = true,
        )
    }
}

@Composable
private fun DeviceRow(d: SavedDevice, onRename: () -> Unit, onPairNowPlaying: () -> Unit, onForget: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    // A compact row instead of ListItem: its insets left too little width for the summary at 360 dp.
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { menu = true }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(Icons.Default.Tv, size = 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(d.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                stringResource(R.string.settings_device_summary, modelName(d.model) ?: d.model ?: stringResource(R.string.settings_device_unknown_model), d.host),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(
                    when {
                        !d.paired -> R.string.settings_device_not_paired
                        d.nowPlayingPaired -> R.string.settings_device_paired_np
                        else -> R.string.settings_device_paired
                    }
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (d.paired) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
            )
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.action_more_options)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.settings_rename)) },
                    leadingIcon = { Icon(Icons.Default.Edit, null) },
                    onClick = { menu = false; onRename() },
                )
                if (d.paired) {
                    DropdownMenuItem(
                        text = { Text(stringResource(if (d.nowPlayingPaired) R.string.remote_repair_now_playing else R.string.pair_np_action)) },
                        leadingIcon = { Icon(Icons.Default.MusicNote, null) },
                        onClick = { menu = false; onPairNowPlaying() },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.settings_forget), color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; onForget() },
                )
            }
        }
    }
}
