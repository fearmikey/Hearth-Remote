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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.ui.common.IconBadge
import com.fearmikey.hearthremote.ui.common.StatusChip
import com.fearmikey.hearthremote.ui.theme.StatusColors

/** Local network permission state (Android 17+ runtime permission; always granted below). */
class LocalNetworkAccess(
    val required: Boolean,
    val granted: Boolean,
    val request: () -> Unit,
)

/**
 * Tracks ACCESS_LOCAL_NETWORK, re-read on every resume (the user may grant it in system settings).
 * [request] shows the system prompt, or opens the app's settings page once Android stops showing
 * it (after two denials). [onGranted] runs when it turns on.
 */
@Composable
fun rememberLocalNetworkAccess(onGranted: () -> Unit = {}): LocalNetworkAccess {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val permission = if (Build.VERSION.SDK_INT >= 37) Manifest.permission.ACCESS_LOCAL_NETWORK else null
    fun check() = permission == null ||
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(check()) }
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        if (ok) onGranted()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val now = check()
        if (now && !granted) onGranted()
        granted = now
    }
    return LocalNetworkAccess(permission != null, granted) {
        val canPrompt = !asked || (activity != null && permission != null &&
            ActivityCompat.shouldShowRequestPermissionRationale(activity, permission))
        if (permission != null && canPrompt) {
            asked = true
            launcher.launch(permission)
        } else {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

/** Notification state ([granted] = the app may post notifications; Android 13+ asks at runtime). */
class NotificationAccess(
    val granted: Boolean,
    val request: () -> Unit,
)

/**
 * Tracks whether the app may post notifications (the runtime permission on Android 13+, or the
 * app's notification switch), re-read on every resume. [request] shows the system prompt on
 * Android 13+ while Android still shows it, else opens the app's notification settings.
 */
@Composable
fun rememberNotificationAccess(onGranted: () -> Unit = {}): NotificationAccess {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null
    fun check() = context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
    var granted by remember { mutableStateOf(check()) }
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        val ok = check()
        granted = ok
        if (ok) onGranted()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val now = check()
        if (now && !granted) onGranted()
        granted = now
    }
    return NotificationAccess(granted) {
        val permissionMissing = permission != null &&
            ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
        val canPrompt = permissionMissing && (!asked || (activity != null &&
            ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)))
        if (permission != null && canPrompt) {
            asked = true
            launcher.launch(permission)
        } else {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

/**
 * First-run setup guide (re-openable from the home menu): live On/Off for the local network
 * permission, plus the two things the app can't check (same network, TV setting).
 */
@Composable
fun SetupGuideDialog(access: LocalNetworkAccess, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.setup_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.setup_intro), style = MaterialTheme.typography.bodyMedium)
                if (access.required) {
                    SetupStep(
                        icon = Icons.Default.Lan,
                        title = stringResource(R.string.setup_step_network_title),
                        body = stringResource(R.string.setup_step_network_body),
                        status = {
                            StatusChip(
                                stringResource(if (access.granted) R.string.value_on else R.string.value_off),
                                if (access.granted) StatusColors.ok else StatusColors.warn,
                            )
                        },
                        action = if (access.granted) null else {
                            { FilledTonalButton(onClick = access.request) { Text(stringResource(R.string.setup_allow)) } }
                        },
                    )
                }
                SetupStep(
                    icon = Icons.Default.Wifi,
                    title = stringResource(R.string.setup_step_wifi_title),
                    body = stringResource(R.string.setup_step_wifi_body),
                )
                SetupStep(
                    icon = Icons.Default.Tv,
                    title = stringResource(R.string.setup_step_tv_title),
                    body = stringResource(R.string.setup_step_tv_body),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_done)) } },
    )
}

@Composable
private fun SetupStep(
    icon: ImageVector,
    title: String,
    body: String,
    status: (@Composable () -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Row {
        IconBadge(icon, size = 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (status != null) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) { status() }
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            if (action != null) Row(Modifier.fillMaxWidth().padding(top = 8.dp)) { action() }
        }
    }
}
