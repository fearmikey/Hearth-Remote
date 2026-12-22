package com.fearmikey.hearthremote.ui.remote

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.fearmikey.hearthremote.data.FavoriteApp
import com.fearmikey.hearthremote.data.Favorites
import com.fearmikey.hearthremote.data.PinResult
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.core.api.LaunchableApp
import com.fearmikey.hearthremote.remote.AppsState
import com.fearmikey.hearthremote.remote.filterApps
import com.fearmikey.hearthremote.ui.common.errorText

/**
 * App launcher: the TV's apps as a searchable grid; tap launches and closes the sheet. Long-press (or
 * the accessibility action) pins an app to the remote screen or unpins it; with a full row a dialog
 * asks which pinned app to replace. A one-time hint explains the gesture until closed or used.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsSheet(
    state: AppsState,
    favorites: List<FavoriteApp>,
    showPinHint: Boolean,
    onRetry: () -> Unit,
    onLaunch: (LaunchableApp) -> Unit,
    onPin: (LaunchableApp) -> PinResult,
    onUnpin: (String) -> Unit,
    onReplacePin: (String, LaunchableApp) -> Unit,
    onDismissPinHint: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by rememberSaveable { mutableStateOf("") }
    var replacing by remember { mutableStateOf<LaunchableApp?>(null) }
    val pinned = remember(favorites) { favorites.mapTo(HashSet()) { it.bundleId } }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.padding(horizontal = 16.dp).imePadding()) {
            Text(stringResource(R.string.apps_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.size(12.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = if (query.isNotEmpty()) {
                    { IconButton(onClick = { query = "" }) { Icon(Icons.Default.Clear, stringResource(R.string.action_clear)) } }
                } else null,
                placeholder = { Text(stringResource(R.string.apps_search)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (showPinHint && state is AppsState.Loaded && state.apps.isNotEmpty()) {
                Spacer(Modifier.size(8.dp))
                PinHint(onDismissPinHint)
            }
            Spacer(Modifier.size(12.dp))
            when (state) {
                AppsState.Idle, AppsState.Loading -> Box(Modifier.fillMaxWidth().heightIn(min = 200.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                is AppsState.Failed -> Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(errorText(state.error), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.size(12.dp))
                    OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.action_try_again)) }
                }
                is AppsState.Loaded -> {
                    val shown = filterApps(state.apps, query, { it.name }, { it.bundleId })
                    if (shown.isEmpty()) {
                        Text(
                            stringResource(R.string.apps_none),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 32.dp).fillMaxWidth(),
                            textAlign = TextAlign.Center,
                        )
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(96.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(shown, key = { it.bundleId }) { app ->
                                AppTile(
                                    app = app,
                                    pinned = app.bundleId in pinned,
                                    onClick = { onLaunch(app) },
                                    onTogglePin = {
                                        if (app.bundleId in pinned) onUnpin(app.bundleId)
                                        else if (onPin(app) == PinResult.Full) replacing = app
                                    },
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.size(24.dp))
        }
    }
    replacing?.let { app ->
        ReplacePinDialog(
            app = app,
            favorites = favorites,
            onReplace = { old -> onReplacePin(old.bundleId, app); replacing = null },
            onDismiss = { replacing = null },
        )
    }
}

@Composable
private fun PinHint(onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.PushPin, null, Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.apps_pin_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.apps_pin_hint_close)) }
        }
    }
}

/** The row is full: pick the pinned app to replace (the new one goes to the end of the row). */
@Composable
private fun ReplacePinDialog(app: LaunchableApp, favorites: List<FavoriteApp>, onReplace: (FavoriteApp) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.PushPin, null) },
        title = { Text(stringResource(R.string.apps_pin_full_title)) },
        text = {
            Column {
                Text(pluralStringResource(R.plurals.apps_pin_full_text, Favorites.MAX, Favorites.MAX, app.name))
                Spacer(Modifier.size(8.dp))
                favorites.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { onReplace(f) }.padding(vertical = 6.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(f.bundleId, f.name, 32.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(f.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppTile(app: LaunchableApp, pinned: Boolean, onClick: () -> Unit, onTogglePin: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val pinLabel = stringResource(if (pinned) R.string.apps_unpin else R.string.apps_pin)
    Box {
        Column(
            Modifier
                .clip(MaterialTheme.shapes.medium)
                .combinedClickable(onLongClickLabel = pinLabel, onLongClick = { menu = true }, onClick = onClick)
                .semantics { customActions = listOf(CustomAccessibilityAction(pinLabel) { onTogglePin(); true }) }
                .padding(vertical = 10.dp, horizontal = 4.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box {
                AppIcon(app.bundleId, app.name, 52.dp)
                if (pinned) PinnedBadge(Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-6).dp))
            }
            Spacer(Modifier.size(6.dp))
            Text(
                app.name,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(pinLabel) },
                leadingIcon = { Icon(Icons.Default.PushPin, null) },
                onClick = { menu = false; onTogglePin() },
            )
        }
    }
}

/**
 * Keyboard: a phone text field mirrored to the focused text field on the TV (each change replaces
 * the TV's text). Opens by itself when the TV focuses a field, or from the Keyboard button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyboardSheet(
    tvFocused: Boolean,
    initialText: String,
    onText: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var value by remember { mutableStateOf(TextFieldValue(initialText, TextRange(initialText.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.padding(horizontal = 16.dp).imePadding()) {
            Text(stringResource(R.string.keyboard_title), style = MaterialTheme.typography.titleLarge)
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(8.dp).clip(CircleShape)
                        .background(if (tvFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(if (tvFocused) R.string.keyboard_focused else R.string.keyboard_not_focused),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(12.dp))
            OutlinedTextField(
                value = value,
                onValueChange = { v ->
                    val changed = v.text != value.text
                    value = v
                    if (changed) onText(v.text)
                },
                placeholder = { Text(stringResource(R.string.keyboard_placeholder)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onDismiss() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                OutlinedButton(onClick = {
                    value = TextFieldValue("")
                    onClear()
                }) { Text(stringResource(R.string.action_clear)) }
                Button(onClick = onDismiss) { Text(stringResource(R.string.action_done)) }
            }
        }
    }
}
