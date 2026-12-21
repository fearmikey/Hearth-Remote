package com.fearmikey.hearthremote.outside

import android.content.Context
import android.content.Intent
import com.fearmikey.hearthremote.MainActivity

/** Intents that open the remote screen for one TV (notification, and later tile/widget/shortcuts). */
object LaunchIntents {
    const val EXTRA_DEVICE_ID = "com.fearmikey.hearthremote.extra.DEVICE_ID"

    /** Opens (or brings back) the app on the remote screen of [deviceId], on top of home. */
    fun openRemote(context: Context, deviceId: String): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtra(EXTRA_DEVICE_ID, deviceId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** The device id an intent asks for, or null. */
    fun deviceIdOf(intent: Intent?): String? =
        intent?.getStringExtra(EXTRA_DEVICE_ID)?.takeIf { it.isNotBlank() }
}
