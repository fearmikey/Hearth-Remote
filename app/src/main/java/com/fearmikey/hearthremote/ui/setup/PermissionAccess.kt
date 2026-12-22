package com.fearmikey.hearthremote.ui.setup

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/**
 * One runtime permission as the UI sees it. [required] is false where Android grants it without
 * asking; [needsSettings] is true once Android stops showing its prompt (after two denials), so
 * [request] opens the app's settings page instead.
 */
class PermissionAccess(
    val required: Boolean,
    val granted: Boolean,
    val needsSettings: Boolean,
    val request: () -> Unit,
)

/** ACCESS_LOCAL_NETWORK: a runtime permission on Android 17+ (always granted below). */
@Composable
fun rememberLocalNetworkAccess(onGranted: () -> Unit = {}): PermissionAccess {
    val context = LocalContext.current
    val permission = if (Build.VERSION.SDK_INT >= 37) Manifest.permission.ACCESS_LOCAL_NETWORK else null
    return rememberPermissionAccess(
        permission = permission,
        check = { permission == null || ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED },
        settingsIntent = {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        },
        onGranted = onGranted,
    )
}

/**
 * Notifications: the POST_NOTIFICATIONS runtime permission on Android 13+, the app's notification
 * switch on every version. Not [PermissionAccess.required] below Android 13 (no prompt there).
 */
@Composable
fun rememberNotificationAccess(onGranted: () -> Unit = {}): PermissionAccess {
    val context = LocalContext.current
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null
    return rememberPermissionAccess(
        permission = permission,
        check = { context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true },
        settingsIntent = {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        },
        onGranted = onGranted,
    )
}

/**
 * Tracks [check], re-read on every resume (the user may change it in system settings). [request]
 * shows the system prompt while Android still shows it, else opens [settingsIntent].
 */
@Composable
private fun rememberPermissionAccess(
    permission: String?,
    check: () -> Boolean,
    settingsIntent: () -> Intent,
    onGranted: () -> Unit,
): PermissionAccess {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var granted by remember { mutableStateOf(check()) }
    // Asked in this guide session; with a denial since, Android only prompts while it wants a rationale.
    var asked by rememberSaveable { mutableStateOf(false) }
    // Bumped after every prompt result and resume, so needsSettings is re-read even when granted stays false.
    var refresh by remember { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        val ok = check()
        granted = ok
        refresh++
        if (ok) onGranted()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val now = check()
        if (now && !granted) onGranted()
        granted = now
        refresh++
    }
    fun permissionMissing() = permission != null &&
        ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
    fun canPrompt(): Boolean = permissionMissing() && (!asked || (activity != null && permission != null &&
        ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)))
    val needsSettings = remember(granted, asked, refresh) { !granted && !canPrompt() && (asked || !permissionMissing()) }
    return PermissionAccess(permission != null, granted, needsSettings) {
        if (permission != null && canPrompt()) {
            asked = true
            launcher.launch(permission)
        } else {
            context.startActivity(settingsIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
