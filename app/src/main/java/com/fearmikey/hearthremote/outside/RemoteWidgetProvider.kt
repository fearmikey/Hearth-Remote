package com.fearmikey.hearthremote.outside

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import com.fearmikey.hearthremote.MainActivity
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.appContainer
import com.fearmikey.hearthremote.data.SavedDevice

/**
 * Home-screen widget (2x1 to 4x1): the last used TV's name (tap = open its remote) and Volume - /
 * Play-Pause / Volume +, sent through [RemoteSessionService] (connects with the saved pairing when
 * no session is live). Without a paired TV every tap opens the app. Re-rendered by
 * [OutsideSurfaces] when devices or the last used TV change.
 */
class RemoteWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { render(context, manager, it) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        render(context, manager, appWidgetId)
    }

    companion object {
        private const val REQ_OPEN = 300
        private const val REQ_ACTION = 310

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, RemoteWidgetProvider::class.java))
            ids.forEach { render(context, manager, it) }
        }

        private fun render(context: Context, manager: AppWidgetManager, id: Int) {
            val store = context.appContainer.store
            val tv = primaryTv(store.devices.value, store.lastDeviceId.value)
            val views = if (Build.VERSION.SDK_INT >= 31) {
                // The launcher picks the layout for the current size.
                RemoteViews(
                    mapOf(
                        SizeF(100f, 40f) to build(context, tv, WidgetLayout.COMPACT),
                        SizeF(WIDE_WIDGET_MIN_DP.toFloat(), 40f) to build(context, tv, WidgetLayout.WIDE),
                    )
                )
            } else {
                val width = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
                build(context, tv, widgetLayoutFor(width))
            }
            manager.updateAppWidget(id, views)
        }

        private fun build(context: Context, tv: SavedDevice?, layout: WidgetLayout): RemoteViews {
            val views = RemoteViews(
                context.packageName,
                if (layout == WidgetLayout.COMPACT) R.layout.widget_remote_compact else R.layout.widget_remote,
            )
            views.setTextViewText(R.id.widget_name, tv?.displayName ?: context.getString(R.string.widget_no_tv))
            val openIntent = tv?.let { LaunchIntents.openRemote(context, it.id) }
                ?: Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val open = PendingIntent.getActivity(context, REQ_OPEN, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            views.setOnClickPendingIntent(R.id.widget_name, open)
            val buttons = listOf(
                Triple(R.id.widget_volume_down, OutsideAction.VOLUME_DOWN, R.string.widget_volume_down),
                Triple(R.id.widget_play_pause, OutsideAction.PLAY_PAUSE, R.string.notif_play_pause),
                Triple(R.id.widget_volume_up, OutsideAction.VOLUME_UP, R.string.widget_volume_up),
            )
            for ((viewId, action, label) in buttons) {
                // Widget taps may start a foreground service (Android 12+ exemption).
                val pi = if (tv == null) open else PendingIntent.getForegroundService(
                    context, REQ_ACTION + action.ordinal,
                    Intent(context, RemoteSessionService::class.java)
                        .setAction(intentActionFor(action))
                        .putExtra(LaunchIntents.EXTRA_DEVICE_ID, tv.id),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                views.setOnClickPendingIntent(viewId, pi)
                views.setContentDescription(viewId, context.getString(label))
            }
            return views
        }
    }
}
