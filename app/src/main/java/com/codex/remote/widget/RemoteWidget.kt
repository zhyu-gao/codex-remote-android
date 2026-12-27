package com.codex.remote.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.codex.remote.MainActivity
import com.codex.remote.R
import com.codex.remote.settings.SettingsRepo

class RemoteWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val settings = SettingsRepo.get(context)
        for (id in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_remote)
            val pending = settings.widgetPending()
            val running = settings.widgetRunning()
            views.setTextViewText(R.id.widget_status, if (pending > 0) "待你处理 $pending 项" else "暂无待办")
            views.setTextViewText(R.id.widget_running, running.ifEmpty { "远程通道后台监听中" })
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_root, pi)
            appWidgetManager.updateAppWidget(id, views)
        }
    }

    companion object {
        fun update(context: Context) {
            try {
                val ids = AppWidgetManager.getInstance(context)
                    .getAppWidgetIds(ComponentName(context, RemoteWidget::class.java))
                if (ids.isNotEmpty()) RemoteWidget().onUpdate(context, AppWidgetManager.getInstance(context), ids)
            } catch (_: Exception) {}
        }
    }
}
