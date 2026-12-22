package com.fearmikey.hearthremote.ui.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.automirrored.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.VideoChat
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fearmikey.hearthremote.apps.BuiltInApp

/**
 * Hearth's own tile for one of Apple's built-in tvOS apps: a diagonal two-color gradient on the
 * same rounded square as the other app tiles, with a white pictogram. The pictograms are Material
 * Symbols (Apache License 2.0, from the material-icons-extended library the app already uses);
 * none of them copies Apple's icons.
 */
@Composable
fun BuiltInAppIcon(app: BuiltInApp, size: Dp, modifier: Modifier = Modifier) {
    val brush = Brush.linearGradient(listOf(Color(app.colorTop), Color(app.colorBottom)))
    val shape = MaterialTheme.shapes.medium
    Box(
        // The light hairline keeps the dark tiles (TV, Apple Events) apart from a dark sheet.
        modifier.size(size).clip(shape).background(brush).border(1.dp, EDGE, shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(app.glyph(), contentDescription = null, tint = Color.White, modifier = Modifier.size(size * GLYPH_FRACTION))
    }
}

private const val GLYPH_FRACTION = 0.6f
private val EDGE = Color.White.copy(alpha = 0.16f)

internal fun BuiltInApp.glyph(): ImageVector = when (this) {
    BuiltInApp.APP_STORE -> Icons.Rounded.ShoppingBag
    BuiltInApp.ARCADE -> Icons.Rounded.SportsEsports
    BuiltInApp.COMPUTERS -> Icons.AutoMirrored.Rounded.ScreenShare
    BuiltInApp.MUSIC -> Icons.Rounded.MusicNote
    BuiltInApp.PHOTOS -> Icons.Rounded.PhotoLibrary
    BuiltInApp.SEARCH -> Icons.Rounded.Search
    BuiltInApp.SETTINGS -> Icons.Rounded.Settings
    BuiltInApp.TV -> Icons.Rounded.OndemandVideo
    BuiltInApp.MOVIES -> Icons.Rounded.MovieCreation
    BuiltInApp.TV_SHOWS -> Icons.Rounded.VideoLibrary
    BuiltInApp.PODCASTS -> Icons.Rounded.Podcasts
    BuiltInApp.FITNESS -> Icons.AutoMirrored.Rounded.DirectionsRun
    BuiltInApp.FACETIME -> Icons.Rounded.VideoChat
    BuiltInApp.SING -> Icons.Rounded.Mic
    BuiltInApp.APPLE_EVENTS -> Icons.Rounded.Event
}
