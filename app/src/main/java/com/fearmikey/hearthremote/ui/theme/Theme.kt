package com.fearmikey.hearthremote.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fearmikey.hearthremote.data.ThemeMode

// Full Material 3 tonal palettes around the brand ember (#B5541B, the primary container), with a
// warm amber tertiary, so every role (surface containers, outlines, inverse colors) is defined for
// both modes instead of falling back to the purple baseline.

private val LightColors = lightColorScheme(
    primary = Color(0xFF953D00),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFB5541B),
    onPrimaryContainer = Color(0xFFFFF3EF),
    inversePrimary = Color(0xFFFFB693),
    secondary = Color(0xFF845239),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFDBCB),
    onSecondaryContainer = Color(0xFF341100),
    tertiary = Color(0xFF775A00),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDF9E),
    onTertiaryContainer = Color(0xFF261A00),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFFFF8F6),
    onBackground = Color(0xFF231915),
    surface = Color(0xFFFFF8F6),
    onSurface = Color(0xFF231915),
    surfaceVariant = Color(0xFFFADDD0),
    onSurfaceVariant = Color(0xFF56423A),
    surfaceTint = Color(0xFF9E4307),
    inverseSurface = Color(0xFF392E29),
    inverseOnSurface = Color(0xFFFFEDE6),
    outline = Color(0xFF897268),
    outlineVariant = Color(0xFFDDC1B5),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFF8F6),
    surfaceDim = Color(0xFFE9D6CE),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFF1EB),
    surfaceContainer = Color(0xFFFEEAE2),
    surfaceContainerHigh = Color(0xFFF8E4DC),
    surfaceContainerHighest = Color(0xFFF2DFD7),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFB693),
    onPrimary = Color(0xFF562000),
    primaryContainer = Color(0xFFB5541B),
    onPrimaryContainer = Color(0xFFFFF3EF),
    inversePrimary = Color(0xFF9E4307),
    secondary = Color(0xFFF9B899),
    onSecondary = Color(0xFF4D2610),
    secondaryContainer = Color(0xFF6B3D26),
    onSecondaryContainer = Color(0xFFFFDBCB),
    tertiary = Color(0xFFF0C048),
    onTertiary = Color(0xFF3F2E00),
    tertiaryContainer = Color(0xFF5A4300),
    onTertiaryContainer = Color(0xFFFFDF9E),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF1B110D),
    onBackground = Color(0xFFF2DFD7),
    surface = Color(0xFF1B110D),
    onSurface = Color(0xFFF2DFD7),
    surfaceVariant = Color(0xFF56423A),
    onSurfaceVariant = Color(0xFFDDC1B5),
    surfaceTint = Color(0xFFFFB693),
    inverseSurface = Color(0xFFF2DFD7),
    inverseOnSurface = Color(0xFF392E29),
    outline = Color(0xFFA48C81),
    outlineVariant = Color(0xFF56423A),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF433731),
    surfaceDim = Color(0xFF1B110D),
    surfaceContainerLowest = Color(0xFF150C08),
    surfaceContainerLow = Color(0xFF231915),
    surfaceContainer = Color(0xFF281D19),
    surfaceContainerHigh = Color(0xFF332823),
    surfaceContainerHighest = Color(0xFF3E322D),
)

/** Dark scheme on true black (saves power on OLED screens); containers step up from black. */
private fun ColorScheme.pureBlack() = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF100B09),
    surfaceContainer = Color(0xFF17110E),
    surfaceContainerHigh = Color(0xFF201915),
    surfaceContainerHighest = Color(0xFF2B231F),
)

/** Semantic status colors, tuned per mode so they keep contrast on light and dark surfaces. */
@Immutable
data class StatusPalette(
    val ok: Color,
    val warn: Color,
    val error: Color,
    val idle: Color,
    val info: Color,
)

private val LightStatus = StatusPalette(
    ok = Color(0xFF1E8A4C),
    warn = Color(0xFFB26A00),
    error = Color(0xFFC62828),
    idle = Color(0xFF7A6D67),
    info = Color(0xFF1F6FAE),
)

private val DarkStatus = StatusPalette(
    ok = Color(0xFF63D394),
    warn = Color(0xFFFFB951),
    error = Color(0xFFFF8A80),
    idle = Color(0xFFA89A93),
    info = Color(0xFF8CC8FF),
)

private val LocalStatusPalette = staticCompositionLocalOf { LightStatus }

/** Status colors used across screens; resolve against the current light/dark palette. */
object StatusColors {
    val ok: Color @Composable @ReadOnlyComposable get() = LocalStatusPalette.current.ok
    val warn: Color @Composable @ReadOnlyComposable get() = LocalStatusPalette.current.warn
    val error: Color @Composable @ReadOnlyComposable get() = LocalStatusPalette.current.error
    val idle: Color @Composable @ReadOnlyComposable get() = LocalStatusPalette.current.idle
    val info: Color @Composable @ReadOnlyComposable get() = LocalStatusPalette.current.info
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

private val AppTypography = Typography().run {
    copy(
        displaySmall = displaySmall.copy(fontWeight = FontWeight.SemiBold),
        headlineLarge = headlineLarge.copy(fontWeight = FontWeight.SemiBold),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = labelSmall.copy(letterSpacing = 0.3.sp),
    )
}

/** Whether the app should render dark for the given [mode]. */
@Composable
@ReadOnlyComposable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/** Material You wallpaper colors exist from Android 12. */
val supportsDynamicColor: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@Composable
fun HearthRemoteTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    pureBlack: Boolean = false,
    content: @Composable () -> Unit,
) {
    val base = when {
        dynamicColor && supportsDynamicColor -> {
            val ctx = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }
    val colors = if (darkTheme && pureBlack) base.pureBlack() else base
    CompositionLocalProvider(LocalStatusPalette provides if (darkTheme) DarkStatus else LightStatus) {
        MaterialTheme(colorScheme = colors, typography = AppTypography, shapes = AppShapes, content = content)
    }
}
