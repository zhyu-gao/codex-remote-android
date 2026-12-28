package com.codex.remote.notify

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.codex.remote.App
import com.codex.remote.net.DeviceInfo
import com.codex.remote.net.RemoteBridge
import com.codex.remote.protocol.arr
import com.codex.remote.protocol.bool
import com.codex.remote.protocol.obj
import com.codex.remote.protocol.str
import com.codex.remote.protocol.strOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * Keeps the remote bridge alive in the background (foreground service) and turns
 * remote events into heads-up notifications:
 *  - a running session finishes (running true -> false)
 *  - a running session has a pending approval / question prompt
 */
class MonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var completionJob: Job? = null
    private var approvalJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as App
        if (app.container.auth.getToken().isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this,
                Notifier.SERVICE_NOTIFICATION_ID,
                Notifier.buildServiceNotification(this),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } catch (_: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        val bridge = app.container.bridge
        bridge.setMonitorMode(true)
        bridge.start()
        if (completionJob?.isActive != true) completionJob = scope.launch { completionLoop(bridge) }
        if (approvalJob?.isActive != true) approvalJob = scope.launch { approvalLoop(bridge) }
        return START_STICKY
    }

    override fun onDestroy() {
        completionJob?.cancel()
        approvalJob?.cancel()
        (application as? App)?.container?.bridge?.setMonitorMode(false)
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun completionLoop(bridge: RemoteBridge) {
        val lastRunning = HashMap<String, Boolean>()
        while (currentCoroutineContext().isActive) {
            try {
                for (dev in bridge.devices.value) {
                    if (!dev.online) continue
                    for (s in dev.recent) {
                        val sid = s.str("id")
                        if (sid.isEmpty()) continue
                        val key = AppVisibility.key(dev.id, sid)
                        val running = s.bool("running") == true
                        val prev = lastRunning[key]
                        lastRunning[key] = running
                        if (prev == true && !running) {
                            val viewing = AppVisibility.foreground && AppVisibility.visibleChatKey == key
                            if (!viewing) {
                                val title = s.str("title").ifEmpty { "未命名会话" }
                                scope.launch { notifyCompletion(bridge, dev, sid, title, key) }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
            delay(1200)
        }
    }

    private suspend fun notifyCompletion(bridge: RemoteBridge, dev: DeviceInfo, sessionId: String, title: String, key: String) {
        var preview = ""
        var needsAnswer = false
        try {
            val res = bridge.rawCommand(dev.id, dev.instanceId, sessionId, action = "getSession", timeoutMs = 8_000).await()
            val msgs = res.obj("session")?.arr("messages") ?: emptyList()
            var lastRelevant: JsonObject? = null
            for (el in msgs) {
                val m = el as? JsonObject ?: continue
                if (m.arr("questions")?.isNotEmpty() == true || m.str("role") == "user") lastRelevant = m
            }
            needsAnswer = lastRelevant?.arr("questions")?.isNotEmpty() == true
            val lastAssistant = msgs.lastOrNull { (it as? JsonObject)?.str("role") == "assistant" } as? JsonObject
            preview = cleanPreview(lastAssistant?.str("content").orEmpty())
        } catch (_: Exception) {
        }
        // User may already be looking at this chat by the time the preview arrives.
        if (AppVisibility.foreground && AppVisibility.visibleChatKey == key) return
        val heading = if (needsAnswer) "任务需要你回答：$title" else "任务已完成：$title"
        val body = when {
            needsAnswer && preview.isNotEmpty() -> preview
            needsAnswer -> "请打开 App 查看并回答问题"
            preview.isNotEmpty() -> preview
            else -> "点击查看会话结果"
        }
        Notifier.notifyTaskDone(this, dev.id, sessionId, heading, body)
    }

    private suspend fun approvalLoop(bridge: RemoteBridge) {
        val notified = HashMap<String, Long>()
        while (currentCoroutineContext().isActive) {
            try {
                if (bridge.connected.value) {
                    pruneOld(notified)
                    for (dev in bridge.devices.value) {
                        if (!dev.online || dev.kind != "cockpit") continue
                        val candidates = dev.recent
                            .filter { it.bool("running") == true }
                            .filter {
                                val sid = it.str("id")
                                !(AppVisibility.foreground && AppVisibility.visibleChatKey == AppVisibility.key(dev.id, sid))
                            }
                            .take(2)
                        for (s in candidates) {
                            val sid = s.str("id")
                            if (sid.isEmpty()) continue
                            val key = AppVisibility.key(dev.id, sid)
                            val title = s.str("title").ifEmpty { "未命名会话" }
                            val prompts = try {
                                val res = bridge.rawCommand(dev.id, dev.instanceId, sid, action = "getControls", timeoutMs = 7_000).await()
                                res.arr("prompts")?.mapNotNull { it as? JsonObject } ?: emptyList()
                            } catch (_: Exception) {
                                null
                            }
                            if (prompts == null) continue
                            bridge.setSessionPrompts(dev.id, sid, prompts)
                            val ids = prompts.mapNotNull { it.strOrNull("id") }.filter { it.isNotEmpty() }.toSet()
                            val it = notified.entries.iterator()
                            while (it.hasNext()) {
                                val e = it.next()
                                if (e.key.startsWith("$key|") && e.key.substringAfterLast('|') !in ids) it.remove()
                            }
                            val viewing = AppVisibility.foreground && AppVisibility.visibleChatKey == key
                            for (p in prompts) {
                                val pid = p.strOrNull("id") ?: continue
                                val idKey = "$key|$pid"
                                if (notified.containsKey(idKey)) continue
                                if (viewing) continue
                                notified[idKey] = System.currentTimeMillis()
                                val kind = p.str("kind")
                                val kindLabel = when (kind) {
                                    "questions" -> "需要你回答问题"
                                    "command" -> "请求执行命令"
                                    "file" -> "请求修改文件"
                                    "permissions" -> "请求额外权限"
                                    else -> "等待授权"
                                }
                                val detail = p.str("heading").ifEmpty { p.str("reason") }
                                    .ifEmpty { (p.arr("questions")?.firstOrNull() as? JsonObject)?.str("title").orEmpty() }
                                val body = if (detail.isNotEmpty()) "$kindLabel：$detail" else kindLabel
                                Notifier.notifyApproval(
                                    context = this,
                                    deviceId = dev.id,
                                    sessionId = sid,
                                    title = "需要审批：$title",
                                    body = body,
                                    promptId = pid,
                                    allow = p.bool("allow") == true,
                                    deny = p.bool("deny") == true,
                                )
                            }
                        }
                    }
                }
                val pendingCount = bridge.pendingPrompts.value.values.sumOf { it.size }
                val runningTitle = bridge.devices.value
                    .flatMap { it.recent }
                    .firstOrNull { it.bool("running") == true }
                    ?.str("title").orEmpty()
                com.codex.remote.settings.SettingsRepo.get(this)
                    .saveWidgetStatus(pendingCount, runningTitle)
                com.codex.remote.widget.RemoteWidget.update(this)
                RemoteTileService.update(this)
            } catch (_: Exception) {
            }
            delay(if (AppVisibility.foreground) 4500 else 7000)
        }
    }

    private fun pruneOld(notified: HashMap<String, Long>) {
        if (notified.size < 64) return
        val cutoff = System.currentTimeMillis() - 2 * 3600 * 1000L
        val it = notified.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value < cutoff) it.remove()
        }
    }

    private fun cleanPreview(raw: String): String {
        if (raw.isBlank()) return ""
        val cleaned = raw
            .replace(Regex("```[\\s\\S]*?```"), " [代码] ")
            .replace(Regex("`([^`]*)`"), "\$1")
            .replace(Regex("!\\[[^\\]]*\\]\\([^)]*\\)"), "")
            .replace(Regex("\\[([^\\]]*)\\]\\([^)]*\\)"), "\$1")
            .replace(Regex("[#>*_~]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (cleaned.length > 90) cleaned.take(90) + "…" else cleaned
    }

    companion object {
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, MonitorService::class.java))
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, MonitorService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}
