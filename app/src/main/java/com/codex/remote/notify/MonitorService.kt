package com.codex.remote.notify

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.IBinder
import android.os.PowerManager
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

/**
 * Keeps the remote bridge alive in the background (foreground service) and turns
 * remote events into heads-up notifications:
 *  - a running session finishes (running true -> false)
 *  - a running session has a pending approval / question prompt
 */
class MonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val runningMutex = Mutex()
    private val notifiedMutex = Mutex()
    private val notifiedPrompts = HashMap<String, Long>()
    private val lastRunning = HashMap<String, Boolean>()
    private val localSendAt = HashMap<String, Long>()
    private var completionJob: Job? = null
    private var signalJob: Job? = null
    private var promptWatchJob: Job? = null
    private var approvalJob: Job? = null
    private var keepaliveJob: Job? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        wakeLock = (getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "codexremote:keepalive")
            ?.apply { setReferenceCounted(false) }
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
        if (signalJob?.isActive != true) signalJob = scope.launch { signalLoop(bridge) }
        if (promptWatchJob?.isActive != true) promptWatchJob = scope.launch { promptWatchLoop(bridge) }
        if (approvalJob?.isActive != true) approvalJob = scope.launch { approvalLoop(bridge) }
        if (keepaliveJob?.isActive != true) keepaliveJob = scope.launch { keepaliveLoop(bridge) }
        registerNetworkCallback(bridge)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val app = application as? App
        if (app?.container?.auth?.getToken()?.isNotEmpty() == true) {
            start(applicationContext)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        unregisterNetworkCallback()
        completionJob?.cancel()
        signalJob?.cancel()
        promptWatchJob?.cancel()
        approvalJob?.cancel()
        keepaliveJob?.cancel()
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        (application as? App)?.container?.bridge?.setMonitorMode(false)
        scope.cancel()
        super.onDestroy()
    }

    private fun pulseWakeLock(timeoutMs: Long = 10_000L) {
        runCatching { wakeLock?.acquire(timeoutMs) }
    }

    private fun registerNetworkCallback(bridge: RemoteBridge) {
        if (networkCallback != null) return
        val cm = connectivityManager ?: return
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                pulseWakeLock(10_000L)
                bridge.onNetworkAvailable()
            }
        }
        try {
            cm.registerNetworkCallback(req, cb)
            networkCallback = cb
        } catch (_: Exception) {
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        try {
            connectivityManager?.unregisterNetworkCallback(cb)
        } catch (_: Exception) {
        }
    }

    private suspend fun keepaliveLoop(bridge: RemoteBridge) {
        while (currentCoroutineContext().isActive) {
            delay(25_000L)
            try {
                if (!bridge.connected.value) pulseWakeLock(10_000L)
                bridge.ensureAlive()
            } catch (_: Exception) {
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun observeRunning(
        bridge: RemoteBridge,
        dev: DeviceInfo,
        sessionId: String,
        title: String,
        running: Boolean,
        fromSnapshot: Boolean,
        fromSend: Boolean = false,
    ) {
        if (sessionId.isEmpty()) return
        val key = AppVisibility.key(dev.id, sessionId)
        val now = System.currentTimeMillis()
        val shouldNotify = runningMutex.withLock {
            val prev = lastRunning[key]
            if (running) {
                lastRunning[key] = true
                if (fromSend) localSendAt[key] = now else localSendAt.remove(key)
                return@withLock false
            }
            val sentAt = localSendAt[key]
            if (fromSnapshot && sentAt != null && now - sentAt < 3_500L) {
                // Ignore a stale snapshot produced before a just-sent turn entered active state.
                return@withLock false
            }
            localSendAt.remove(key)
            lastRunning[key] = false
            prev == true
        }
        if (shouldNotify) {
            val viewing = AppVisibility.foreground && AppVisibility.visibleChatKey == key
            if (!viewing) {
                val safeTitle = title.ifEmpty {
                    dev.recent.firstOrNull { it.str("id") == sessionId }?.str("title").orEmpty()
                }.ifEmpty { "未命名会话" }
                scope.launch { notifyCompletion(bridge, dev, sessionId, safeTitle, key) }
            }
        }
    }

    private suspend fun signalLoop(bridge: RemoteBridge) {
        bridge.runningSignals.collect { sig ->
            try {
                val dev = bridge.getDevice(sig.deviceId) ?: return@collect
                observeRunning(
                    bridge = bridge,
                    dev = dev,
                    sessionId = sig.sessionId,
                    title = sig.title,
                    running = sig.running,
                    fromSnapshot = false,
                    fromSend = sig.fromSend,
                )
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun completionLoop(bridge: RemoteBridge) {
        bridge.snapshotSeq.collect { seq ->
            if (seq == 0L) return@collect
            try {
                for (dev in bridge.devices.value) {
                    if (!dev.online) continue
                    for (s in dev.recent) {
                        val sid = s.str("id")
                        if (sid.isEmpty()) continue
                        observeRunning(
                            bridge = bridge,
                            dev = dev,
                            sessionId = sid,
                            title = s.str("title"),
                            running = s.bool("running") == true,
                            fromSnapshot = true,
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun notifyCompletion(bridge: RemoteBridge, dev: DeviceInfo, sessionId: String, title: String, key: String) {
        var preview = ""
        var needsAnswer = false
        var resolvedTitle = title
        try {
            val res = bridge.rawCommand(dev.id, dev.instanceId, sessionId, action = "getSession", timeoutMs = 8_000).await()
            val sessionObj = res.obj("session")
            if (resolvedTitle.isBlank() || resolvedTitle == "未命名会话") {
                resolvedTitle = sessionObj?.str("title").orEmpty().ifEmpty { resolvedTitle }
            }
            val msgs = sessionObj?.arr("messages") ?: emptyList()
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
        val heading = if (needsAnswer) "任务需要你回答：$resolvedTitle" else "任务已完成：$resolvedTitle"
        val body = when {
            needsAnswer && preview.isNotEmpty() -> preview
            needsAnswer -> "请打开 App 查看并回答问题"
            preview.isNotEmpty() -> preview
            else -> "点击查看会话结果"
        }
        Notifier.notifyTaskDone(this, dev.id, sessionId, heading, body)
    }

    private suspend fun processPrompts(
        dev: DeviceInfo,
        sid: String,
        title: String,
        prompts: List<JsonObject>,
    ) {
        val key = AppVisibility.key(dev.id, sid)
        val ids = prompts.mapNotNull { it.strOrNull("id") }.filter { it.isNotEmpty() }.toSet()
        val staleIds = ArrayList<String>()
        val freshPrompts = ArrayList<JsonObject>()
        val viewing = AppVisibility.foreground && AppVisibility.visibleChatKey == key
        notifiedMutex.withLock {
            pruneOld(notifiedPrompts)
            val it = notifiedPrompts.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (e.key.startsWith("$key|")) {
                    val pid = e.key.substringAfterLast('|')
                    if (pid !in ids) {
                        staleIds.add(pid)
                        it.remove()
                    }
                }
            }
            if (!viewing) {
                val now = System.currentTimeMillis()
                for (p in prompts) {
                    val pid = p.strOrNull("id") ?: continue
                    val idKey = "$key|$pid"
                    if (notifiedPrompts.containsKey(idKey)) continue
                    notifiedPrompts[idKey] = now
                    freshPrompts.add(p)
                }
            }
        }
        for (pid in staleIds) {
            Notifier.clearApprovalNotification(this, dev.id, sid, pid)
        }
        for (p in freshPrompts) {
            val pid = p.strOrNull("id") ?: continue
            val kind = p.str("kind")
            val kindLabel = when (kind) {
                "questions" -> "需要你回答问题"
                "command" -> "请求执行命令"
                "file" -> "请求修改文件"
                "permissions" -> "请求额外权限"
                else -> "等待授权"
            }
            val rawDetail = p.str("heading")
                .ifEmpty { p.str("reason") }
                .ifEmpty { (p.arr("questions")?.firstOrNull() as? JsonObject)?.str("title").orEmpty() }
                .ifEmpty { p.str("details").lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty() }
            val detail = if (rawDetail.length > 90) rawDetail.take(90) + "…" else rawDetail
            val body = if (detail.isNotEmpty()) "$kindLabel：$detail" else kindLabel
            Notifier.notifyApproval(
                context = this,
                deviceId = dev.id,
                sessionId = sid,
                title = "需要审批：${title.ifEmpty { "未命名会话" }}",
                body = body,
                promptId = pid,
                allow = p.bool("allow") == true,
                deny = p.bool("deny") == true,
            )
        }
    }

    private suspend fun promptWatchLoop(bridge: RemoteBridge) {
        bridge.pendingPrompts.collect { map ->
            try {
                for ((key, prompts) in map) {
                    val sep = key.indexOf('|')
                    if (sep <= 0 || sep >= key.length - 1) continue
                    val deviceId = key.substring(0, sep)
                    val sid = key.substring(sep + 1)
                    val dev = bridge.getDevice(deviceId) ?: continue
                    val title = dev.recent.firstOrNull { it.str("id") == sid }?.str("title").orEmpty()
                    processPrompts(dev, sid, title, prompts)
                }
                val cleared = ArrayList<Triple<String, String, String>>()
                notifiedMutex.withLock {
                    val it = notifiedPrompts.entries.iterator()
                    while (it.hasNext()) {
                        val e = it.next()
                        val lastSep = e.key.lastIndexOf('|')
                        if (lastSep <= 0) continue
                        val sessionKey = e.key.substring(0, lastSep)
                        if (sessionKey !in map) {
                            val sep = sessionKey.indexOf('|')
                            if (sep > 0 && sep < sessionKey.length - 1) {
                                cleared.add(
                                    Triple(
                                        sessionKey.substring(0, sep),
                                        sessionKey.substring(sep + 1),
                                        e.key.substring(lastSep + 1),
                                    ),
                                )
                            }
                            it.remove()
                        }
                    }
                }
                for ((devId, sid, pid) in cleared) {
                    Notifier.clearApprovalNotification(this, devId, sid, pid)
                }
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun approvalLoop(bridge: RemoteBridge) {
        while (currentCoroutineContext().isActive) {
            try {
                if (bridge.connected.value) {
                    val knownRunningKeys = runningMutex.withLock {
                        lastRunning.filterValues { it }.keys.toSet()
                    }
                    for (dev in bridge.devices.value) {
                        if (!dev.online || dev.kind != "cockpit") continue
                        val seen = HashSet<String>()
                        val candidatePairs = ArrayList<Pair<String, String>>()
                        for (s in dev.recent) {
                            val sid = s.str("id")
                            if (sid.isEmpty()) continue
                            val key = AppVisibility.key(dev.id, sid)
                            if (s.bool("running") == true || key in knownRunningKeys) {
                                if (AppVisibility.foreground && AppVisibility.visibleChatKey == key) continue
                                if (seen.add(sid)) candidatePairs.add(sid to s.str("title"))
                            }
                        }
                        val prefix = "${dev.id}|"
                        for (key in knownRunningKeys) {
                            if (!key.startsWith(prefix)) continue
                            val sid = key.removePrefix(prefix)
                            if (sid.isEmpty() || (AppVisibility.foreground && AppVisibility.visibleChatKey == key)) continue
                            if (seen.add(sid)) candidatePairs.add(sid to "")
                        }
                        for ((sid, rawTitle) in candidatePairs.take(6)) {
                            val title = rawTitle.ifEmpty { "未命名会话" }
                            val prompts = try {
                                val res = bridge.rawCommand(dev.id, dev.instanceId, sid, action = "getControls", timeoutMs = 7_000).await()
                                if (res.bool("running") == false) {
                                    observeRunning(bridge, dev, sid, title, false, fromSnapshot = false)
                                }
                                res.arr("prompts")?.mapNotNull { it as? JsonObject } ?: emptyList()
                            } catch (_: Exception) {
                                null
                            }
                            if (prompts == null) continue
                            bridge.setSessionPrompts(dev.id, sid, prompts)
                            processPrompts(dev, sid, title, prompts)
                        }
                    }
                }
                val pendingCount = bridge.pendingPrompts.value.values.sumOf { it.size }
                val firstPendingKey = bridge.pendingPrompts.value.entries.firstOrNull { it.value.isNotEmpty() }?.key
                val firstRunningPair = bridge.devices.value
                    .asSequence()
                    .flatMap { dev -> dev.recent.asSequence().map { dev to it } }
                    .firstOrNull { (_, s) -> s.bool("running") == true }
                val runningTitle = firstRunningPair?.second?.str("title").orEmpty()
                var targetDevId = ""
                var targetSid = ""
                var targetTitle = ""
                if (firstPendingKey != null) {
                    val sep = firstPendingKey.indexOf('|')
                    if (sep > 0 && sep < firstPendingKey.length - 1) {
                        targetDevId = firstPendingKey.substring(0, sep)
                        targetSid = firstPendingKey.substring(sep + 1)
                        targetTitle = bridge.getDevice(targetDevId)?.recent
                            ?.firstOrNull { it.str("id") == targetSid }?.str("title").orEmpty()
                    }
                } else if (firstRunningPair != null) {
                    targetDevId = firstRunningPair.first.id
                    targetSid = firstRunningPair.second.str("id")
                    targetTitle = runningTitle
                }
                com.codex.remote.settings.SettingsRepo.get(this)
                    .saveWidgetStatus(pendingCount, runningTitle, targetDevId, targetSid, targetTitle)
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
