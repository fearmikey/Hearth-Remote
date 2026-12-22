package com.fearmikey.hearthremote.ui.remote

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import com.fearmikey.hearthremote.remote.volumePercent
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.fearmikey.hearthremote.remote.SwitchAction
import com.fearmikey.hearthremote.remote.SwitcherItem
import com.fearmikey.hearthremote.remote.TvAvailability
import com.fearmikey.hearthremote.remote.showSwitcher
import com.fearmikey.hearthremote.remote.switchAction
import com.fearmikey.hearthremote.remote.switcherItems
import com.fearmikey.hearthremote.ui.common.StatusChip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.VolumeKeyBridge
import com.fearmikey.hearthremote.appContainer
import com.fearmikey.hearthremote.core.api.MediaCommand
import com.fearmikey.hearthremote.core.api.PlaybackState
import com.fearmikey.hearthremote.core.api.PowerState
import com.fearmikey.hearthremote.core.api.PressType
import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.data.PadMode
import com.fearmikey.hearthremote.remote.AppsState
import com.fearmikey.hearthremote.remote.NowPlayingStatus
import com.fearmikey.hearthremote.remote.RemoteStatus
import com.fearmikey.hearthremote.remote.RemoteViewModel
import com.fearmikey.hearthremote.tv.CoreError
import com.fearmikey.hearthremote.ui.common.NudgeCard
import com.fearmikey.hearthremote.ui.common.errorRes
import com.fearmikey.hearthremote.ui.common.errorText
import com.fearmikey.hearthremote.ui.theme.StatusColors

/**
 * Remote for one paired TV: connection state with Reconnect, now playing (or the hint to pair it),
 * touchpad / d-pad, the button grid, the apps sheet and the keyboard sheet. Volume keys, keep
 * screen on and haptics follow the settings while this screen is open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteScreen(
    vm: RemoteViewModel,
    deviceId: String,
    onBack: () -> Unit,
    onPair: () -> Unit,
    onPairNowPlaying: () -> Unit,
    onSettings: () -> Unit,
    /** Picked another TV in the title's switcher: open its remote, or its pairing when unpaired. */
    onSwitch: (SwitchAction) -> Unit = {},
) {
    val container = LocalContext.current.appContainer
    val settings by container.store.settings.collectAsState()
    val entries by container.entries.collectAsState()
    val entry = entries.firstOrNull { it.id == deviceId } ?: remember(deviceId) { container.entry(deviceId) }
    LaunchedEffect(deviceId) { vm.open(deviceId) }
    // Phone locked / app in background: the ViewModel closes the session after a grace period and
    // reconnects when the screen is visible again.
    LifecycleStartEffect(vm) {
        vm.onForeground()
        // After a switch the old screen is disposed while the new TV's session is already open:
        // only the screen that owns the session may start its idle close.
        onStopOrDispose { if (vm.deviceId == null || vm.deviceId == deviceId) vm.onBackground() }
    }

    val status by vm.status.collectAsState()
    val power by vm.power.collectAsState()
    val keyboard by vm.keyboard.collectAsState()
    val np by vm.nowPlaying.collectAsState()
    val npStatus by vm.nowPlayingStatus.collectAsState()
    val artwork by vm.artwork.collectAsState()
    val apps by vm.apps.collectAsState()
    val allFavorites by container.store.favorites.collectAsState()
    val favorites = allFavorites[deviceId].orEmpty()
    LaunchedEffect(apps) { (apps as? AppsState.Loaded)?.let { vm.refreshFavoriteNames(it.apps) } }
    val connected = status == RemoteStatus.Connected
    val volumeControl by vm.volumeControl.collectAsState()
    val volumeLevel by vm.volumeLevel.collectAsState()
    val volumeLabelLevel by vm.volumeLabelLevel.collectAsState()
    // Unknown (null) counts as available: only a TV that said "no volume" greys the buttons out.
    val volumeUnavailable = connected && volumeControl == false
    val volumeEnabled = connected && !volumeUnavailable
    var showVolumeHelp by rememberSaveable { mutableStateOf(false) }
    val view = LocalView.current
    val haptics by rememberUpdatedState(settings.haptics)
    fun buzz() { if (haptics) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
    fun press(key: RemoteKey, type: PressType = PressType.TAP) { buzz(); vm.press(key, type) }

    // Keep the screen on while the remote is open (setting).
    DisposableEffect(settings.keepScreenOn) {
        view.keepScreenOn = settings.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }
    // Hardware volume keys change the TV's volume while connected (setting). When the TV can't
    // change the volume they stay with the phone instead of being swallowed.
    DisposableEffect(settings.volumeKeys, volumeEnabled) {
        VolumeKeyBridge.handler = if (settings.volumeKeys && volumeEnabled) {
            { up -> vm.press(if (up) RemoteKey.VOLUME_UP else RemoteKey.VOLUME_DOWN) }
        } else null
        onDispose { VolumeKeyBridge.handler = null }
    }

    val snackbar = remember { SnackbarHostState() }
    val res = LocalResources.current
    LaunchedEffect(vm) {
        vm.errors.collect { snackbar.showSnackbar(res.getString(errorRes(it))) }
    }

    var showApps by rememberSaveable { mutableStateOf(false) }
    var showKeyboard by rememberSaveable { mutableStateOf(false) }
    var keyboardAuto by rememberSaveable { mutableStateOf(false) }
    // The TV focused a text field: open the keyboard; close it again if it opened by itself.
    LaunchedEffect(keyboard.focused) {
        if (keyboard.focused && !showKeyboard) { showKeyboard = true; keyboardAuto = true }
        if (!keyboard.focused && keyboardAuto) { showKeyboard = false; keyboardAuto = false }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    // Tap the name to switch TVs (only with two or more saved TVs).
                    val switchItems = remember(entries, deviceId) { switcherItems(entries, deviceId) }
                    val canSwitch = showSwitcher(switchItems)
                    var switcherOpen by remember { mutableStateOf(false) }
                    val switchLabel = stringResource(R.string.remote_switch_tv)
                    Box {
                        Row(
                            if (canSwitch) {
                                Modifier
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable(onClickLabel = switchLabel, role = Role.Button) { switcherOpen = true }
                                    .padding(end = 4.dp)
                            } else Modifier,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f, fill = false)) {
                                Text(entry?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    stringResource(
                                        when (status) {
                                            RemoteStatus.Connected -> if (power == PowerState.OFF) R.string.remote_status_asleep else R.string.remote_status_connected
                                            RemoteStatus.Connecting -> R.string.remote_status_connecting
                                            RemoteStatus.NotPaired -> R.string.home_not_paired
                                            is RemoteStatus.Failed -> R.string.remote_status_disconnected
                                        }
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = when (status) {
                                        RemoteStatus.Connected -> if (power == PowerState.OFF) StatusColors.idle else StatusColors.ok
                                        RemoteStatus.Connecting -> StatusColors.info
                                        else -> StatusColors.warn
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (canSwitch) Icon(Icons.Default.ArrowDropDown, switchLabel)
                        }
                        TvSwitcherMenu(
                            expanded = switcherOpen && canSwitch,
                            items = switchItems,
                            onDismiss = { switcherOpen = false },
                            onPick = { item -> switcherOpen = false; onSwitch(switchAction(item)) },
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back)) }
                },
                actions = {
                    IconButton(onClick = { buzz(); vm.togglePower() }, enabled = connected) {
                        Icon(
                            Icons.Default.PowerSettingsNew,
                            stringResource(if (power == PowerState.ON) R.string.remote_turn_off else R.string.remote_turn_on),
                            tint = if (!connected) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                            else if (power == PowerState.ON) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // Settings sits in the top-right corner (owner's preference); pairing "Show what's playing"
                    // again lives there, per device.
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, stringResource(R.string.nav_settings)) }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().padding(horizontal = 12.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (val s = status) {
                RemoteStatus.Connecting -> LinearProgressIndicator(Modifier.fillMaxWidth())
                RemoteStatus.NotPaired -> StatusBanner(stringResource(R.string.remote_not_paired), stringResource(R.string.remote_pair), onPair)
                is RemoteStatus.Failed -> StatusBanner(
                    errorText(s.error),
                    stringResource(if (s.error == CoreError.NOT_PAIRED) R.string.remote_pair else R.string.remote_reconnect),
                    if (s.error == CoreError.NOT_PAIRED) onPair else vm::reconnect,
                )
                RemoteStatus.Connected -> Unit
            }

            when (val n = npStatus) {
                NowPlayingStatus.Connected -> NowPlayingCard(
                    np = np,
                    artwork = artwork,
                    onPrevious = { buzz(); vm.media(MediaCommand.PREVIOUS) },
                    onPlayPause = { buzz(); vm.playPause() },
                    onNext = { buzz(); vm.media(MediaCommand.NEXT) },
                    onSeek = vm::seek,
                )
                is NowPlayingStatus.Failed -> Text(
                    stringResource(R.string.np_unavailable, errorText(n.error)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                NowPlayingStatus.Connecting -> Unit
                NowPlayingStatus.Unpaired -> if (connected && !settings.nowPlayingHintDismissed && entry != null && !entry.nowPlayingPaired
                ) {
                    NudgeCard(
                        icon = Icons.Default.MusicNote,
                        title = stringResource(R.string.np_hint_title),
                        text = stringResource(R.string.np_hint_body),
                        actionLabel = stringResource(R.string.np_hint_action),
                        onAction = onPairNowPlaying,
                        onDismiss = { container.store.updateSettings { it.copy(nowPlayingHintDismissed = true) } },
                    )
                }
            }

            // Apps pinned from the Apps sheet (hidden when none are pinned).
            if (favorites.isNotEmpty()) {
                FavoritesRow(
                    favorites = favorites,
                    enabled = connected,
                    onLaunch = { app -> buzz(); vm.launch(app.bundleId) },
                    onUnpin = { app -> vm.unpin(app.bundleId) },
                )
            }

            val modes = listOf(PadMode.TOUCHPAD to R.string.remote_mode_touchpad, PadMode.DPAD to R.string.remote_mode_dpad)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                modes.forEachIndexed { i, (mode, label) ->
                    SegmentedButton(
                        selected = settings.padMode == mode,
                        onClick = { container.store.updateSettings { it.copy(padMode = mode) } },
                        shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                        icon = {
                            SegmentedButtonDefaults.Icon(settings.padMode == mode) {
                                Icon(if (mode == PadMode.TOUCHPAD) Icons.Default.TouchApp else Icons.Default.Gamepad, null, Modifier.size(SegmentedButtonDefaults.IconSize))
                            }
                        },
                        label = { Text(stringResource(label), maxLines = 1) },
                    )
                }
            }

            val padModifier = Modifier.fillMaxWidth().weight(1f).heightIn(min = 160.dp)
            if (settings.padMode == PadMode.TOUCHPAD) {
                Touchpad(
                    swipeMode = settings.swipeMode,
                    sensitivity = settings.touchSensitivity,
                    onTouch = vm::touch,
                    onArrow = { press(it) },
                    onSelect = { press(RemoteKey.SELECT) },
                    modifier = padModifier,
                )
            } else {
                DPad(onKey = { press(it) }, modifier = padModifier)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                RemoteButton(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.remote_back), { press(RemoteKey.MENU) }, enabled = connected)
                RemoteButton(
                    Icons.Default.Home, stringResource(R.string.remote_home), { press(RemoteKey.HOME) },
                    onLongClick = { press(RemoteKey.HOME, PressType.HOLD) }, enabled = connected,
                )
                RemoteButton(
                    playPauseIcon(if (npStatus == NowPlayingStatus.Connected) np?.state else null),
                    stringResource(R.string.remote_play_pause), { press(RemoteKey.PLAY_PAUSE) }, enabled = connected, emphasized = true,
                )
                RemoteButton(Icons.Default.Tune, stringResource(R.string.remote_control_center), { press(RemoteKey.CONTROL_CENTER) }, enabled = connected)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                RemoteButton(Icons.AutoMirrored.Filled.VolumeDown, stringResource(R.string.remote_volume_down), { press(RemoteKey.VOLUME_DOWN) }, enabled = volumeEnabled)
                RemoteButton(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.remote_volume_up), { press(RemoteKey.VOLUME_UP) }, enabled = volumeEnabled)
                RemoteButton(Icons.Default.Apps, stringResource(R.string.remote_apps), { buzz(); vm.loadApps(); showApps = true }, enabled = connected)
                RemoteButton(Icons.Default.Keyboard, stringResource(R.string.remote_keyboard), { buzz(); keyboardAuto = false; showKeyboard = true }, enabled = connected)
            }
            // The TV reports a real level: a slim slider under the buttons. Dragging sends Volume −/+
            // presses until the TV reaches the picked level. The view model only exposes a level once
            // it is known to be real (absolute volume announced, or seen moving), so the slider can
            // appear but doesn't vanish again (HDMI-CEC TVs report a fixed level: never a slider).
            val level = volumeLevel
            if (volumeEnabled && level != null) {
                VolumeSlider(level = level, labelLevel = volumeLabelLevel ?: level, onDrag = vm::dragVolume, onRelease = vm::releaseVolume)
            }
            if (volumeUnavailable) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.remote_volume_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { showVolumeHelp = true }) { Text(stringResource(R.string.remote_volume_unavailable_why)) }
                }
            }
        }
    }

    if (showVolumeHelp) {
        AlertDialog(
            onDismissRequest = { showVolumeHelp = false },
            title = { Text(stringResource(R.string.remote_volume_help_title)) },
            text = { Text(stringResource(R.string.remote_volume_help_body)) },
            confirmButton = { TextButton(onClick = { showVolumeHelp = false }) { Text(stringResource(R.string.remote_volume_help_ok)) } },
        )
    }

    if (showApps) {
        AppsSheet(
            state = apps,
            favorites = favorites,
            showPinHint = !settings.pinHintDismissed,
            onRetry = { vm.loadApps(force = true) },
            onLaunch = { app -> buzz(); vm.launch(app.bundleId); showApps = false },
            onPin = vm::pin,
            onUnpin = vm::unpin,
            onReplacePin = vm::replacePin,
            onDismissPinHint = { container.store.updateSettings { it.copy(pinHintDismissed = true) } },
            onDismiss = { showApps = false },
        )
    }
    if (showKeyboard) {
        KeyboardSheet(
            tvFocused = keyboard.focused,
            initialText = keyboard.text.orEmpty(),
            onText = vm::setText,
            onClear = vm::clearText,
            onDismiss = { showKeyboard = false; keyboardAuto = false },
        )
    }
}

/**
 * TV volume slider with a percentage; only shown while the TV reports its level. [level] places the
 * handle (the finger's or picked level while presses go out), [labelLevel] is the number shown.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VolumeSlider(level: Float, labelLevel: Float, onDrag: (Float) -> Unit, onRelease: () -> Unit) {
    val label = stringResource(R.string.remote_volume_level)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Filled.VolumeUp, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        val interaction = remember { MutableInteractionSource() }
        val state = remember { SliderState(value = level) }
        SideEffect { if (state.value != level) state.value = level }
        // Slim: a thin track and a short handle, so the row stays compact under the buttons.
        Slider(
            state = state,
            onValueChange = onDrag,
            onValueChangeFinished = onRelease,
            interactionSource = interaction,
            thumb = { SliderDefaults.Thumb(interactionSource = interaction, thumbSize = DpSize(4.dp, 24.dp)) },
            track = {
                SliderDefaults.Track(sliderState = it, modifier = Modifier.height(6.dp), drawStopIndicator = null, thumbTrackGapSize = 4.dp)
            },
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp).semantics { contentDescription = label },
        )
        Text(
            stringResource(R.string.remote_volume_percent, volumePercent(labelLevel)),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 40.dp),
        )
    }
}

/** The title's TV list: every saved TV in home order, the current one checked. */
@Composable
private fun TvSwitcherMenu(expanded: Boolean, items: List<SwitcherItem>, onDismiss: () -> Unit, onPick: (SwitcherItem) -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, modifier = Modifier.widthIn(min = 240.dp)) {
        items.forEach { item ->
            DropdownMenuItem(
                text = {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            item.subtitle ?: stringResource(R.string.home_added_by_address),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            when (item.availability) {
                                TvAvailability.ONLINE -> StatusChip(stringResource(R.string.home_online), StatusColors.ok)
                                TvAvailability.OFFLINE -> StatusChip(stringResource(R.string.home_offline), StatusColors.idle)
                                TvAvailability.NOT_SEEN -> StatusChip(stringResource(R.string.home_not_seen), StatusColors.idle)
                            }
                            if (!item.paired) StatusChip(stringResource(R.string.home_not_paired), MaterialTheme.colorScheme.tertiary)
                        }
                    }
                },
                leadingIcon = {
                    if (item.current) Icon(Icons.Default.Check, stringResource(R.string.remote_switch_current), tint = MaterialTheme.colorScheme.primary)
                    else Spacer(Modifier.size(24.dp))
                },
                onClick = { onPick(item) },
                modifier = Modifier.semantics { selected = item.current },
            )
        }
    }
}

@Composable
private fun StatusBanner(text: String, action: String, onAction: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.ErrorOutline, null, Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}

/**
 * Icon for the Play/Pause button. The real state comes from now playing; without it (not paired,
 * or disconnected) the button shows a combined play/pause glyph instead of guessing.
 */
private fun playPauseIcon(state: PlaybackState?): ImageVector = when (state) {
    PlaybackState.PLAYING, PlaybackState.LOADING -> Icons.Default.Pause
    PlaybackState.PAUSED, PlaybackState.STOPPED -> Icons.Default.PlayArrow
    else -> PlayPauseGlyph
}

private val PlayPauseGlyph: ImageVector by lazy {
    ImageVector.Builder("PlayPause", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            // play triangle
            moveTo(3f, 6f); lineTo(3f, 18f); lineTo(12f, 12f); close()
            // pause bars
            moveTo(14f, 6f); lineTo(16.5f, 6f); lineTo(16.5f, 18f); lineTo(14f, 18f); close()
            moveTo(18.5f, 6f); lineTo(21f, 6f); lineTo(21f, 18f); lineTo(18.5f, 18f); close()
        }
    }.build()
}
