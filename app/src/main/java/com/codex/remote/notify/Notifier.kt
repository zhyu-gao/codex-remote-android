package com.codex.remote.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.codex.remote.MainActivity
import com.codex.remote.R

object Notifier {
    const val CHANNEL_APPROVAL = "codex_approval"
    const val CHANNEL_TASK_DONE = "codex_task_done"
    const val CHANNEL_SERVICE = "codex_monitor"
    const val SERVICE_NOTIFICATION_ID = 1001
    private const val NOTIF_ID_APPROVAL = 2001
    private const val NOTIF_ID_TASK_DONE = 2002

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_APPROVAL) == null) {
            val ch = NotificationChannel(CHANNEL_APPROVAL, "审批请求提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "收到新的审批或问答请求时弹窗提醒"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 350, 200, 350)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(ch)
        }
        if (nm.getNotificationChannel(CHANNEL_TASK_DONE) == null) {
            val ch = NotificationChannel(CHANNEL_TASK_DONE, "任务完成提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "会话任务执行完成时弹窗提醒"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 300, 150, 300)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(ch)
        }
        if (nm.getNotificationChannel(CHANNEL_SERVICE) == null) {
            val ch = NotificationChannel(CHANNEL_SERVICE, "后台任务监听", NotificationManager.IMPORTANCE_LOW).apply {
                description = "保持连接以接收任务完成与审批提醒（常驻静默通知）"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun chatPendingIntent(context: Context, deviceId: String, sessionId: String, title: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("chat_device_id", deviceId)
            putExtra("chat_session_id", sessionId)
            putExtra("chat_title", title)
        }
        return PendingIntent.getActivity(
            context,
            (deviceId + "|" + sessionId).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun buildServiceNotification(context: Context): Notification {
        ensureChannels(context)
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_remote)
            .setContentTitle("Codex Remote 正在后台监听")
            .setContentText("任务完成与审批请求将弹窗提醒")
            .setContentIntent(pi)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    fun notifyApproval(context: Context, deviceId: String, sessionId: String, title: String, body: String) {
        ensureChannels(context)
        val n = NotificationCompat.Builder(context, CHANNEL_APPROVAL)
            .setSmallIcon(R.drawable.ic_stat_remote)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(chatPendingIntent(context, deviceId, sessionId, title))
            .build()
        post(context, "approval_${deviceId}_$sessionId", NOTIF_ID_APPROVAL, n)
    }

    fun notifyTaskDone(context: Context, deviceId: String, sessionId: String, title: String, body: String) {
        ensureChannels(context)
        val n = NotificationCompat.Builder(context, CHANNEL_TASK_DONE)
            .setSmallIcon(R.drawable.ic_stat_remote)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(chatPendingIntent(context, deviceId, sessionId, title))
            .build()
        post(context, "done_${deviceId}_$sessionId", NOTIF_ID_TASK_DONE, n)
    }

    fun clearSessionNotifications(context: Context, deviceId: String, sessionId: String) {
        val nm = NotificationManagerCompat.from(context)
        try {
            nm.cancel("approval_${deviceId}_$sessionId", NOTIF_ID_APPROVAL)
            nm.cancel("done_${deviceId}_$sessionId", NOTIF_ID_TASK_DONE)
        } catch (_: Exception) {
        }
    }

    private fun post(context: Context, tag: String, id: Int, n: Notification) {
        try {
            NotificationManagerCompat.from(context).notify(tag, id, n)
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }
    }
}
