package com.codex.remote.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.codex.remote.MainActivity
import com.codex.remote.R
import com.codex.remote.settings.SettingsRepo

data class NotificationHealth(
    val appEnabled: Boolean,
    val approvalEnabled: Boolean,
    val taskDoneEnabled: Boolean,
    val serviceEnabled: Boolean,
    val ignoringBatteryOpt: Boolean,
)

object Notifier {
    const val CHANNEL_APPROVAL = "codex_approval"
    const val CHANNEL_TASK_DONE = "codex_task_done"
    const val CHANNEL_SERVICE = "codex_monitor"
    const val SERVICE_NOTIFICATION_ID = 1001
    private const val GROUP_ALERTS = "codex_remote_alerts"
    private const val NOTIF_ID_APPROVAL = 2001
    private const val NOTIF_ID_TASK_DONE = 2002
    private const val NOTIF_ID_RESULT = 2003
    private const val NOTIF_ID_TEST = 2004

    fun checkHealth(context: Context): NotificationHealth {
        ensureChannels(context)
        val appEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        fun chEnabled(id: String): Boolean {
            if (Build.VERSION.SDK_INT < 26 || nm == null) return appEnabled
            val ch = nm.getNotificationChannel(id) ?: return appEnabled
            return ch.importance != NotificationManager.IMPORTANCE_NONE
        }
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoring = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        return NotificationHealth(
            appEnabled = appEnabled,
            approvalEnabled = appEnabled && chEnabled(CHANNEL_APPROVAL),
            taskDoneEnabled = appEnabled && chEnabled(CHANNEL_TASK_DONE),
            serviceEnabled = appEnabled && chEnabled(CHANNEL_SERVICE),
            ignoringBatteryOpt = ignoring,
        )
    }

    fun sendTestNotification(context: Context): Boolean {
        val health = checkHealth(context)
        if (!health.appEnabled) return false
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context, 9001, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_TASK_DONE)
            .setSmallIcon(R.drawable.ic_stat_remote)
            .setContentTitle("Codex Remote 测试通知")
            .setContentText("如果你看到了这条消息，说明通知渠道工作正常。")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify("test_notification", NOTIF_ID_TEST, n)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_APPROVAL) == null) {
            val ch = NotificationChannel(CHANNEL_APPROVAL, "审批请求提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "收到新的审批或问答请求时弹窗提醒"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 350, 200, 350)
                // Approval content may include sensitive commands; hide details on a secure lockscreen.
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            nm.createNotificationChannel(ch)
        }
        if (nm.getNotificationChannel(CHANNEL_TASK_DONE) == null) {
            val ch = NotificationChannel(CHANNEL_TASK_DONE, "任务完成提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "会话任务执行完成时弹窗提醒"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 300, 150, 300)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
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

    private fun decisionPendingIntent(
        context: Context,
        deviceId: String,
        sessionId: String,
        promptId: String,
        decision: String,
    ): PendingIntent {
        val intent = Intent(context, ApprovalActionReceiver::class.java).apply {
            action = ApprovalActionReceiver.ACTION_DECISION
            putExtra(ApprovalActionReceiver.EXTRA_DEVICE_ID, deviceId)
            putExtra(ApprovalActionReceiver.EXTRA_SESSION_ID, sessionId)
            putExtra(ApprovalActionReceiver.EXTRA_PROMPT_ID, promptId)
            putExtra(ApprovalActionReceiver.EXTRA_DECISION, decision)
        }
        return PendingIntent.getBroadcast(
            context,
            "$deviceId|$sessionId|$promptId|$decision".hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun approvalTag(deviceId: String, sessionId: String, promptId: String): String =
        if (promptId.isEmpty()) "approval_${deviceId}_$sessionId" else "approval_${deviceId}_${sessionId}_$promptId"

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

    fun notifyApproval(
        context: Context,
        deviceId: String,
        sessionId: String,
        title: String,
        body: String,
        promptId: String = "",
        allow: Boolean = false,
        deny: Boolean = false,
    ) {
        ensureChannels(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_APPROVAL)
            .setSmallIcon(R.drawable.ic_stat_remote)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setGroup(GROUP_ALERTS)
            .setSortKey(System.currentTimeMillis().toString())
            .setContentIntent(chatPendingIntent(context, deviceId, sessionId, title))

        val canDecide = promptId.isNotEmpty() && (allow || deny)
        if (canDecide) {
            if (allow) {
                builder.addAction(
                    NotificationCompat.Action.Builder(
                        R.drawable.ic_stat_remote, "允许一次",
                        decisionPendingIntent(context, deviceId, sessionId, promptId, "accept"),
                    ).setAuthenticationRequired(true).build(),
                )
            }
            if (deny) {
                builder.addAction(
                    NotificationCompat.Action.Builder(
                        R.drawable.ic_stat_remote, "拒绝",
                        decisionPendingIntent(context, deviceId, sessionId, promptId, "decline"),
                    ).setAuthenticationRequired(true).build(),
                )
            }
        } else {
            val open = NotificationCompat.Action.Builder(
                R.drawable.ic_stat_remote, "打开回答",
                chatPendingIntent(context, deviceId, sessionId, title),
            ).setAuthenticationRequired(true).build()
            builder.addAction(open)
        }
        post(context, approvalTag(deviceId, sessionId, promptId), NOTIF_ID_APPROVAL, builder.build())
    }

    fun notifyTaskDone(context: Context, deviceId: String, sessionId: String, title: String, body: String) {
        if (SettingsRepo.get(context).isDndNow()) return
        ensureChannels(context)
        val n = NotificationCompat.Builder(context, CHANNEL_TASK_DONE)
            .setSmallIcon(R.drawable.ic_stat_remote)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setGroup(GROUP_ALERTS)
            .setSortKey(System.currentTimeMillis().toString())
            .setContentIntent(chatPendingIntent(context, deviceId, sessionId, title))
            .build()
        post(context, "done_${deviceId}_$sessionId", NOTIF_ID_TASK_DONE, n)
    }

    fun notifyDecisionResult(context: Context, title: String, approved: Boolean, succeeded: Boolean) {
        if (SettingsRepo.get(context).isDndNow()) return
        ensureChannels(context)
        val text = when {
            !succeeded -> "提交失败，请打开 App 重试"
            approved -> "已允许本次操作"
            else -> "已拒绝本次操作"
        }
        val n = NotificationCompat.Builder(context, CHANNEL_TASK_DONE)
            .setSmallIcon(R.drawable.ic_stat_remote)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setTimeoutAfter(6_000)
            .setGroup(GROUP_ALERTS)
            .build()
        post(context, "decision_result", NOTIF_ID_RESULT, n)
    }

    fun clearApprovalNotification(context: Context, deviceId: String, sessionId: String, promptId: String) {
        try {
            NotificationManagerCompat.from(context).cancel(approvalTag(deviceId, sessionId, promptId), NOTIF_ID_APPROVAL)
        } catch (_: Exception) {
        }
    }

    fun clearSessionNotifications(context: Context, deviceId: String, sessionId: String) {
        val nm = NotificationManagerCompat.from(context)
        try {
            val prefix = "approval_${deviceId}_${sessionId}"
            for (active in nm.activeNotifications) {
                if (active.tag != null && (active.tag == prefix || active.tag.startsWith(prefix + "_"))) {
                    nm.cancel(active.tag, active.id)
                }
            }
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
