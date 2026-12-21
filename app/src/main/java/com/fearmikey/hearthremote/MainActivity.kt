package com.fearmikey.hearthremote

import android.app.UiModeManager
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.edit
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.fearmikey.hearthremote.data.ThemeMode
import com.fearmikey.hearthremote.outside.LaunchIntents
import com.fearmikey.hearthremote.remote.volumeKeyToRemote
import com.fearmikey.hearthremote.ui.AppRoot
import com.fearmikey.hearthremote.ui.theme.HearthRemoteTheme
import com.fearmikey.hearthremote.ui.theme.isDark
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Hardware volume keys while the remote screen is open: the screen sets [handler] (only when the
 * setting is on) and clears it when it leaves. Returns true when the key was handled.
 */
object VolumeKeyBridge {
    @Volatile
    var handler: ((up: Boolean) -> Unit)? = null
}

class MainActivity : ComponentActivity() {
    /** Remote screen asked for by the launching intent (notification, tile, widget, shortcut). */
    private val launchDeviceId = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Must run before super.onCreate: swaps Theme.HearthRemote.Starting for the app theme.
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A recreated activity already shows what the intent asked for.
        if (savedInstanceState == null) launchDeviceId.value = LaunchIntents.deviceIdOf(intent)
        setContent {
            val settings by appContainer.store.settings.collectAsState()
            val dark = settings.themeMode.isDark()
            // Tell the system the app's own theme, so the cold-start splash matches it (Android 12+).
            LaunchedEffect(settings.themeMode) { applySplashNightMode(settings.themeMode) }
            // System bar icons follow the app's mode (which may differ from the system's).
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
                )
                onDispose {}
            }
            HearthRemoteTheme(darkTheme = dark, dynamicColor = settings.dynamicColor, pureBlack = settings.pureBlack) {
                val launchId by launchDeviceId.collectAsState()
                AppRoot(launchDeviceId = launchId, onLaunchHandled = { launchDeviceId.value = null })
            }
        }
    }

    // launchMode singleTop: a tap on the notification while the app is open arrives here.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        LaunchIntents.deviceIdOf(intent)?.let { launchDeviceId.value = it }
    }

    // Consume both down and up so the phone's own volume panel never shows.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val handler = VolumeKeyBridge.handler
        if (volumeKeyToRemote(keyCode) != null && handler != null) {
            handler(keyCode == KeyEvent.KEYCODE_VOLUME_UP)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (volumeKeyToRemote(keyCode) != null && VolumeKeyBridge.handler != null) return true
        return super.onKeyUp(keyCode, event)
    }

    private fun applySplashNightMode(mode: ThemeMode) {
        if (Build.VERSION.SDK_INT < 31) return
        val ui = getSystemService(UiModeManager::class.java) ?: return
        val night = when (mode) {
            ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
            ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
            ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
        }
        // Setting it changes the configuration (and recreates the activity), so only when it changed.
        val prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE)
        if (prefs.getInt(KEY_SPLASH_NIGHT, UiModeManager.MODE_NIGHT_AUTO) == night) return
        prefs.edit { putInt(KEY_SPLASH_NIGHT, night) }
        ui.setApplicationNightMode(night)
    }

    private companion object {
        const val UI_PREFS = "ui"
        const val KEY_SPLASH_NIGHT = "splash_night_mode"

        // Same scrims androidx.activity uses for 3-button navigation by default.
        val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }
}
