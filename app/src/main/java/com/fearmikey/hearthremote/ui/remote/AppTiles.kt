package com.fearmikey.hearthremote.ui.remote

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.appContainer
import com.fearmikey.hearthremote.apps.AppIcons
import com.fearmikey.hearthremote.apps.BuiltInApps
import com.fearmikey.hearthremote.data.FavoriteApp
import com.fearmikey.hearthremote.data.Favorites

/**
 * Square app tile. Apple's built-in apps always get Hearth's own local tile ([BuiltInAppIcon], no
 * network). Other apps: with Settings → Show app icons on, the App Store icon (loaded on first show,
 * cached on disk); otherwise, while loading or when there is none, the first letter or digit of the
 * app's name on the primary container color.
 */
@Composable
fun AppIcon(bundleId: String, name: String, size: Dp, modifier: Modifier = Modifier) {
    val builtIn = remember(bundleId, name) { BuiltInApps.find(bundleId, name) }
    if (builtIn != null) {
        BuiltInAppIcon(builtIn, size, modifier)
        return
    }
    val icon = rememberAppIcon(bundleId)
    if (icon != null) {
        // Square (iOS) icons fill the tile; landscape tvOS icons are fitted on a neutral tile instead of cropped.
        val square = icon.height > 0 && icon.width.toFloat() / icon.height in 0.87f..1.15f
        Box(
            modifier.size(size).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Image(icon, contentDescription = null, contentScale = if (square) ContentScale.Crop else ContentScale.Fit, modifier = Modifier.size(size))
        }
        return
    }
    Box(
        modifier.size(size).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            appInitial(name, bundleId),
            style = if (size >= 48.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

/** The icon for [bundleId] when app icons are on and one exists; null means "show the letter tile". */
@Composable
private fun rememberAppIcon(bundleId: String): ImageBitmap? {
    val context = LocalContext.current
    val settings by context.appContainer.store.settings.collectAsState()
    val on = settings.appIcons
    val repo = remember(context) { AppIcons.repository(context) }
    val icon by produceState(if (on) repo.cached(bundleId) else null, bundleId, on) {
        value = if (on) repo.icon(bundleId) else null
    }
    return icon
}

internal fun appInitial(name: String, bundleId: String): String =
    (name.firstOrNull { it.isLetterOrDigit() } ?: bundleId.substringAfterLast('.').firstOrNull { it.isLetterOrDigit() })
        ?.uppercase() ?: "?"

/** Small pin badge drawn on pinned tiles in the Apps sheet. */
@Composable
fun PinnedBadge(modifier: Modifier = Modifier) {
    Box(
        modifier.size(18.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.tertiary),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.PushPin, stringResource(R.string.apps_pinned), Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onTertiary)
    }
}

/**
 * Pinned apps on the remote screen: one compact line (about 62 dp tall) of up to [Favorites.MAX]
 * tiles. Tap launches; long-press (or the accessibility action) offers Unpin. The caller hides the
 * row when nothing is pinned.
 */
@Composable
fun FavoritesRow(
    favorites: List<FavoriteApp>,
    enabled: Boolean,
    onLaunch: (FavoriteApp) -> Unit,
    onUnpin: (FavoriteApp) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rowLabel = stringResource(R.string.favorites_row)
    BoxWithConstraints(modifier.fillMaxWidth().semantics { contentDescription = rowLabel }) {
        val gap = 4.dp
        // Six tiles always fit the width (360 dp phones: about 52 dp each); fewer pins keep the same size.
        val tileWidth = min((maxWidth - gap * (Favorites.MAX - 1)) / Favorites.MAX, 72.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            favorites.forEach { app ->
                FavoriteTile(app, tileWidth, enabled, onClick = { onLaunch(app) }, onUnpin = { onUnpin(app) })
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FavoriteTile(app: FavoriteApp, width: Dp, enabled: Boolean, onClick: () -> Unit, onUnpin: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val openLabel = stringResource(R.string.favorites_open, app.name)
    val unpinLabel = stringResource(R.string.apps_unpin)
    Box {
        Column(
            Modifier
                .width(width)
                .clip(MaterialTheme.shapes.medium)
                .combinedClickable(onClickLabel = openLabel, onLongClickLabel = unpinLabel, onLongClick = { menu = true }, onClick = onClick)
                .semantics { customActions = listOf(CustomAccessibilityAction(unpinLabel) { onUnpin(); true }) }
                .alpha(if (enabled) 1f else 0.5f)
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AppIcon(app.bundleId, app.name, 36.dp)
            Spacer(Modifier.size(2.dp))
            Text(
                app.name,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(unpinLabel) },
                leadingIcon = { Icon(Icons.Default.PushPin, null) },
                onClick = { menu = false; onUnpin() },
            )
        }
    }
}
