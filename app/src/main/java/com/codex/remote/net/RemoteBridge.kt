package com.codex.remote.net

import com.codex.remote.crypto.B64
import com.codex.remote.crypto.E2ECrypto
import com.codex.remote.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*
import okhttp3.*
import java.util.concurrent.TimeUnit
import kotlin.random.Random

data class RemoteInstance(
    val id: String,
    val online: Boolean,
    val projects: List<JsonObject>,
    val recent: List<JsonObject>,
)

data class RunningSignal(
    val deviceId: String,
    val sessionId: String,
    val running: Boolean,
    val title: String = "",
    val fromSend: Boolean = false,
)

data class DeviceInfo(
    val id: String,
    val name: String,
    val online: Boolean,
    val kind: String,
    val accountBridge: Boolean,
    val instanceId: String,
    val projects: List<JsonObject>,
    val recent: List<JsonObject>,
    val instances: List<RemoteInstance> = emptyList(),
)

class CommandCall(val id: String, val deferred: Deferred<JsonObject>) {
    suspend fun await(): JsonObject = deferred.await()
}

private class PendingReq(
    val action: String,
    val deferred: CompletableDeferred<JsonObject>,
    val timeoutJob: Job,
)

private class Link(
    val deviceId: String,
    var keys: E2ECrypto.Ephemeral? = null,
    var nonce: String? = null,
    var peer: String? = null,
    var cipher: E2ECrypto.Channel? = null,
    var readyTimer: Job? = null,
    var retryTimer: Job? = null,
    var outTail: Deferred<Unit> = CompletableDeferred(Unit),
)

class RemoteBridge(
    private val auth: AuthRepo,
    private val parentScope: CoroutineScope,
    context: android.content.Context? = null,
) {
    private val cachePrefs = context?.applicationContext?.getSharedPreferences("codex_remote_cache", android.content.Context.MODE_PRIVATE)
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]) + dispatcher)

    private val _devices = MutableStateFlow<List<DeviceInfo>>(emptyList())
    val devices: StateFlow<List<DeviceInfo>> = _devices.asStateFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    private val _snapshotSeq = MutableStateFlow(0L)
    val snapshotSeq: StateFlow<Long> = _snapshotSeq.asStateFlow()

    private val _runningSignals = MutableSharedFlow<RunningSignal>(extraBufferCapacity = 64)
    val runningSignals = _runningSignals.asSharedFlow()

    private val _events = MutableSharedFlow<JsonObject>(extraBufferCapacity = 128)
    val events = _events.asSharedFlow()

    private val _reconnecting = MutableStateFlow(false)
    val reconnecting: StateFlow<Boolean> = _reconnecting.asStateFlow()

    private val _lastDisconnectReason = MutableStateFlow("")
    val lastDisconnectReason: StateFlow<String> = _lastDisconnectReason.asStateFlow()

    private val _pendingPrompts = MutableStateFlow<Map<String, List<JsonObject>>>(emptyMap())
    val pendingPrompts: StateFlow<Map<String, List<JsonObject>>> = _pendingPrompts.asStateFlow()

    private val lastSnapshotDigests = HashMap<String, String>()
    private var lastCacheWriteAt = 0L

    private fun loadCachedDevices() {
        val raw = cachePrefs?.getString(KEY_CACHED_DEVICES, null).orEmpty()
        if (raw.isBlank() || rawDevices.isNotEmpty()) return
        val parsed = runCatching { appJson.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return
        val list = parsed.mapNotNull { it as? JsonObject }
        if (list.isNotEmpty()) {
            rawDevices = list
            emitState()
        }
    }

    private fun persistCache(force: Boolean = false) {
        val prefs = cachePrefs ?: return
        val now = System.currentTimeMillis()
        if (!force && now - lastCacheWriteAt < 8_000L) return
        lastCacheWriteAt = now
        val compact = JsonArray(
            rawDevices.map { dev ->
                val slim = LinkedHashMap<String, JsonElement>()
                for ((k, v) in dev) {
                    if (k != "snapshot") slim[k] = v
                }
                JsonObject(slim)
            }
        )
        runCatching {
            val encoded = compact.toString()
            if (encoded.length <= 1_500_000) {
                prefs.edit().putString(KEY_CACHED_DEVICES, encoded).apply()
            }
        }
    }

    private fun clearCache() {
        lastCacheWriteAt = 0L
        cachePrefs?.edit()?.remove(KEY_CACHED_DEVICES)?.apply()
    }

    fun setSessionPrompts(deviceId: String, sessionId: String, prompts: List<JsonObject>) {
        val key = promptKey(deviceId, sessionId)
        val cur = _pendingPrompts.value
        if (prompts.isEmpty()) {
            if (cur.containsKey(key)) _pendingPrompts.value = cur - key
        } else if (cur[key] != prompts) {
            _pendingPrompts.value = cur + (key to prompts)
        }
    }

    fun pendingPromptCount(deviceId: String, sessionId: String): Int =
        _pendingPrompts.value[promptKey(deviceId, sessionId)].orEmpty().size

    fun reportSessionRunning(
        deviceId: String,
        sessionId: String,
        running: Boolean,
        title: String = "",
        fromSend: Boolean = false,
    ) {
        if (deviceId.isEmpty() || sessionId.isEmpty()) return
        _runningSignals.tryEmit(RunningSignal(deviceId, sessionId, running, title, fromSend))
    }

    // Raw state objects keyed by device id (mutated only on serial scope)
    private var rawDevices = listOf<JsonObject>()
    private val links = HashMap<String, Link>()
    private var ws: WebSocket? = null
    private var pendingWs: WebSocket? = null
    private var frameChannel: Channel<String>? = null
    private var frameJob: Job? = null
    private var running = false
    private var isForeground = true
    private var monitorMode = false
    private var reconnectJob: Job? = null
    private var connectWatchdogJob: Job? = null
    private var connectStartedAt = 0L
    private var reconnectAttempts = 0
    @Volatile
    private var lastInboundAt = 0L
    @Volatile
    private var lastProbeAt = 0L
    private val pending = HashMap<String, PendingReq>()
    private val clientHttp: OkHttpClient = auth.httpClient.newBuilder()
        .pingInterval(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private fun wsUrl(): String {
        val base = auth.getBase()
        val wsBase = when {
            base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
            base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
            else -> base
        }
        return "$wsBase/ws?role=phone"
    }

    private fun randomCommandId(): String = (1..4).joinToString("") { String.format("%08x", Random.nextInt()) }

    private fun emitEvent(obj: JsonObject) { _events.tryEmit(obj) }

    private val selectedInstances = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun selectInstance(deviceId: String, instanceId: String) {
        selectedInstances[deviceId] = instanceId
        scope.launch { emitState() }
    }

    fun restoreInstanceSelection(saved: Map<String, String>) {
        for ((k, v) in saved) if (v.isNotEmpty()) selectedInstances[k] = v
    }

    private fun emitState() {
        _connected.value = currentSocketOpen
        _devices.value = rawDevices.map { d ->
            val caps = d.obj("capabilities")
            val capsKind = caps?.strOrNull("kind") ?: ""
            val arr = d.arr("instances") ?: JsonArray(emptyList())
            val all = arr.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                RemoteInstance(
                    id = o.str("id").ifEmpty { "__default__" },
                    online = o.bool("online") == true,
                    projects = (o.arr("projects") ?: JsonArray(emptyList())).mapNotNull { it as? JsonObject },
                    recent = (o.arr("recent") ?: JsonArray(emptyList())).mapNotNull { it as? JsonObject },
                )
            }
            val chosen = selectedInstances[d.str("id")]?.let { want -> all.firstOrNull { it.id == want } }
                ?: all.firstOrNull()
            val projects = chosen?.projects
                ?: (d.arr("projects") ?: JsonArray(emptyList())).mapNotNull { it as? JsonObject }
            val recent = chosen?.recent ?: emptyList()
            val iid = chosen?.id ?: d.strOrNull("instanceId") ?: "__default__"
            DeviceInfo(
                id = d.str("id"),
                name = d.str("name").ifEmpty { d.str("id") },
                online = d.bool("online") == true,
                kind = capsKind.ifEmpty { "agent" },
                accountBridge = caps?.bool("accountBridge") ?: false,
                instanceId = iid,
                projects = projects,
                recent = recent,
                instances = all,
            )
        }
    }

    private var currentSocketOpen = false
    private var connecting = false

    init {
        scope.launch {
            if (auth.getToken().isNotEmpty()) {
                loadCachedDevices()
            }
        }
    }

    fun start() {
        scope.launch { startOnScope() }
    }

    private fun startOnScope() {
        if (auth.getToken().isEmpty()) return
        if ((ws != null && currentSocketOpen) || (pendingWs != null && connecting)) return
        connecting = true
        connectStartedAt = System.currentTimeMillis()
        running = true
        reconnectJob?.cancel()
        reconnectJob = null
        connectWatchdogJob?.cancel()

        val req = Request.Builder().url(wsUrl()).build()
        val ch = Channel<String>(Channel.UNLIMITED)
        frameChannel = ch
        frameJob?.cancel()
        frameJob = scope.launch {
            for (text in ch) {
                try { receiveFrame(text) } catch (e: Exception) {
                    try { ws?.close(1008, "protocol error") } catch (_: Exception) {}
                }
            }
        }

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                scope.launch {
                    if (!running || (!isForeground && !monitorMode)) {
                        try { webSocket.close(1000, "inactive") } catch (_: Exception) {}
                        if (pendingWs === webSocket) pendingWs = null
                        connecting = false
                        return@launch
                    }
                    connectWatchdogJob?.cancel()
                    pendingWs = null
                    ws = webSocket
                    connecting = false
                    reconnectAttempts = 0
                    val now = System.currentTimeMillis()
                    lastInboundAt = now
                    lastProbeAt = now
                    currentSocketOpen = true
                    _reconnecting.value = false
                    _syncing.value = true
                    _connected.value = true
                    // Ask gateway for fresh presence; encrypted phone.refresh runs once peers join.
                    wsSendJson(buildJsonObject { put("type", "refresh") })
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                lastInboundAt = System.currentTimeMillis()
                ch.trySend(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                val why = if (reason.isNotBlank()) "连接关闭($code): $reason" else "连接关闭($code)"
                scope.launch { handleSocketClosed(webSocket, why) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val why = "连接断开: ${t.message?.take(60) ?: t.javaClass.simpleName}"
                scope.launch { handleSocketClosed(webSocket, why) }
            }
        }
        val created = clientHttp.newWebSocket(req, listener)
        pendingWs = created
        connectWatchdogJob = scope.launch {
            delay(20_000L)
            if (pendingWs === created && connecting) {
                try { created.cancel() } catch (_: Exception) {}
                handleSocketClosed(created, "连接握手超时")
            }
        }
        emitState()
    }

    private fun handleSocketClosed(closedWs: WebSocket, reason: String = "连接中断") {
        if (pendingWs === closedWs) {
            pendingWs = null
            connectWatchdogJob?.cancel()
        }
        if (ws !== closedWs) {
            if (ws == null && pendingWs == null) {
                connecting = false
                if (running && (isForeground || monitorMode)) {
                    _lastDisconnectReason.value = reason
                    scheduleReconnect(nextBackoffMs())
                }
            }
            return
        }
        connectWatchdogJob?.cancel()
        connecting = false
        currentSocketOpen = false
        ws = null
        _lastDisconnectReason.value = reason
        for (id in links.keys.toList()) dropLink(id)
        links.clear()
        lastSnapshotDigests.clear()
        _syncing.value = false
        _connected.value = false
        rejectAllPending("连接中断，正在重连…")
        emitState()
        scheduleReconnect(nextBackoffMs())
    }

    private fun nextBackoffMs(): Long {
        val steps = longArrayOf(2_000L, 4_000L, 8_000L, 15_000L, 30_000L)
        val idx = reconnectAttempts.coerceAtMost(steps.lastIndex)
        reconnectAttempts = (reconnectAttempts + 1).coerceAtMost(steps.lastIndex)
        return steps[idx]
    }

    private fun scheduleReconnect(delayMs: Long) {
        reconnectJob?.cancel()
        if (!running || (!isForeground && !monitorMode) || auth.getToken().isEmpty()) return
        _reconnecting.value = true
        reconnectJob = scope.launch {
            delay(delayMs)
            startOnScope()
        }
    }

    private fun forceReconnectOnScope(reason: String) {
        val old = ws
        val inflight = pendingWs
        ws = null
        pendingWs = null
        connectWatchdogJob?.cancel()
        connecting = false
        currentSocketOpen = false
        reconnectAttempts = 0
        _lastDisconnectReason.value = reason
        try { old?.cancel() } catch (_: Exception) {}
        try { inflight?.cancel() } catch (_: Exception) {}
        for (id in links.keys.toList()) dropLink(id)
        links.clear()
        lastSnapshotDigests.clear()
        _connected.value = false
        _syncing.value = false
        rejectAllPending(reason)
        emitState()
        startOnScope()
    }

    /** Called when Android reports a usable network (e.g. Wi-Fi <-> 5G handoff). */
    fun onNetworkAvailable() {
        scope.launch {
            if (auth.getToken().isEmpty() || (!isForeground && !monitorMode)) return@launch
            running = true
            reconnectAttempts = 0
            reconnectJob?.cancel()
            val now = System.currentTimeMillis()
            if (ws == null || !currentSocketOpen) {
                if (!connecting) startOnScope()
                else if (now - connectStartedAt > 3_000L) forceReconnectOnScope("网络切换，正在重连…")
            } else if (now - lastInboundAt > 25_000L) {
                // Probe silently first; watchdog forces reconnect if gateway doesn't respond.
                lastProbeAt = now
                wsSendJson(buildJsonObject { put("type", "refresh") })
            }
        }
    }

    /** Called by MonitorService watchdog to recover from silent NAT/Doze drops. */
    fun ensureAlive() {
        scope.launch {
            if (auth.getToken().isEmpty() || (!isForeground && !monitorMode)) return@launch
            running = true
            if (ws == null || !currentSocketOpen) {
                if (!connecting) {
                    reconnectJob?.cancel()
                    startOnScope()
                }
                return@launch
            }
            val now = System.currentTimeMillis()
            if (lastProbeAt > lastInboundAt && now - lastProbeAt > 15_000L) {
                forceReconnectOnScope("心跳无响应，正在重连…")
            } else if (now - lastInboundAt > 50_000L) {
                lastProbeAt = now
                wsSendJson(buildJsonObject { put("type", "refresh") })
            }
        }
    }

    fun stop(clearCachedDevices: Boolean = false) {
        scope.launch {
            running = false
            connecting = false
            reconnectAttempts = 0
            reconnectJob?.cancel()
            connectWatchdogJob?.cancel()
            val old = ws
            val inflight = pendingWs
            ws = null
            pendingWs = null
            currentSocketOpen = false
            _reconnecting.value = false
            _syncing.value = false
            try { old?.close(1000, "stop") } catch (_: Exception) {}
            try { inflight?.cancel() } catch (_: Exception) {}
            for (id in links.keys.toList()) dropLink(id)
            links.clear()
            lastSnapshotDigests.clear()
            if (clearCachedDevices) {
                rawDevices = emptyList()
                clearCache()
            }
            _pendingPrompts.value = emptyMap()
            _connected.value = false
            rejectAllPending("已退出连接")
            emitState()
        }
    }

    fun onAppShow() {
        scope.launch {
            isForeground = true
            reconnectAttempts = 0
            if (auth.getToken().isEmpty()) return@launch
            if (rawDevices.isEmpty()) loadCachedDevices()
            val now = System.currentTimeMillis()
            if (ws == null || !currentSocketOpen) {
                if (!connecting) startOnScope()
            } else if (lastProbeAt > lastInboundAt && now - lastProbeAt > 12_000L) {
                forceReconnectOnScope("连接已失效，正在重建…")
            } else {
                _syncing.value = true
                lastProbeAt = now
                wsSendJson(buildJsonObject { put("type", "refresh") })
                sendInner(buildJsonObject { put("type", "phone.refresh") })
            }
            emitEvent(buildJsonObject { put("type", "local.appShow") })
        }
    }

    fun onAppHide() {
        scope.launch {
            isForeground = false
            persistCache(force = true)
            if (!monitorMode) {
                reconnectJob?.cancel()
                _reconnecting.value = false
            }
        }
    }

    /** Keeps the websocket alive while the background monitor service is running. */
    fun setMonitorMode(enabled: Boolean) {
        scope.launch {
            monitorMode = enabled
            if (enabled && auth.getToken().isNotEmpty() && (ws == null || !currentSocketOpen)) {
                startOnScope()
            }
        }
    }

    fun refresh() {
        scope.launch {
            if (currentSocketOpen) {
                _syncing.value = true
                wsSendJson(buildJsonObject { put("type", "refresh") })
                sendInner(buildJsonObject { put("type", "phone.refresh") })
            }
        }
    }

    private fun wsSendJson(obj: JsonObject) {
        try { ws?.send(obj.toString()) } catch (_: Exception) {}
    }

    private fun dropLink(id: String) {
        val l = links.remove(id)
        l?.readyTimer?.cancel()
        l?.retryTimer?.cancel()
        lastSnapshotDigests.keys.removeAll { it.startsWith("$id|") }
    }

    private fun clearLinkTimers(l: Link) {
        l.readyTimer?.cancel()
        l.retryTimer?.cancel()
    }

    private suspend fun sendOuter(obj: JsonObject) {
        if (currentSocketOpen) {
            ws?.send(obj.toString())
        }
    }

    private fun scheduleJoin(row: JsonObject, delayMs: Long = 0L) {
        val id = row.str("id")
        if (!currentSocketOpen || links.containsKey(id)) return
        val placeholder = Link(id)
        links[id] = placeholder
        placeholder.retryTimer = scope.launch {
            if (delayMs > 0) delay(delayMs)
            if (links[id] !== placeholder || !currentSocketOpen) return@launch
            val current = rawDevices.firstOrNull { it.str("id") == id }
            if (current != null && current.bool("online") == false) {
                links.remove(id)
                return@launch
            }
            beginJoin(row, placeholder)
        }
    }

    private fun beginJoin(row: JsonObject, link: Link) {
        val keys = E2ECrypto.ephemeral()
        val nonce = E2ECrypto.randomKey()
        link.keys = keys
        link.nonce = nonce
        link.outTail = CompletableDeferred(Unit)
        if (!currentSocketOpen || links[link.deviceId] !== link) return
        wsSendJson(buildJsonObject {
            put("type", "join")
            put("deviceId", link.deviceId)
            put("nonce", nonce)
            put("publicKey", keys.publicKeyB64)
        })
        link.readyTimer?.cancel()
        link.readyTimer = scope.launch {
            delay(20_000)
            if (links[link.deviceId] !== link || link.cipher != null) return@launch
            links.remove(link.deviceId)
            scheduleJoin(row, 3000)
        }
    }

    private suspend fun receiveFrame(text: String) {
        val frame = runCatching { appJson.parseToJsonElement(text) as JsonObject }.getOrNull() ?: return
        when (frame.str("type")) {
            "presence" -> {
                val arr = frame.arr("devices") ?: return
                val idsIn = HashSet<String>()
                for (d in arr) (d as? JsonObject)?.let { idsIn.add(it.str("id")) }
                for (id in links.keys.toList()) {
                    val stillOnline = arr.any { (it as? JsonObject)?.str("id") == id && (it as? JsonObject)?.bool("online") == true }
                    if (!stillOnline || !idsIn.contains(id)) dropLink(id)
                }
                val next = ArrayList<JsonObject>()
                for (el in arr) {
                    val row = el as? JsonObject ?: continue
                    val id = row.str("id")
                    val old = rawDevices.firstOrNull { it.str("id") == id }
                    if (links.containsKey(id) && old != null) { next.add(old); continue }
                    val map = LinkedHashMap<String, JsonElement>(row)
                    if (old != null) {
                        map["instances"] = old.arr("instances") ?: JsonArray(emptyList())
                        map["projects"] = old.arr("projects") ?: JsonArray(emptyList())
                        if (old.containsKey("snapshot")) map["snapshot"] = old["snapshot"]!!
                        for (k in listOf("agentVersion", "agentKind", "capabilities", "supportsImages")) {
                            if (old.containsKey(k)) map[k] = old[k]!!
                        }
                    }
                    next.add(JsonObject(map))
                }
                rawDevices = next
                for (d in rawDevices) if (d.bool("online") == true && !links.containsKey(d.str("id"))) scheduleJoin(d)
                emitState()
            }
            "leave" -> {
                val id = frame.str("deviceId")
                val link = links[id]
                if (link != null && (link.peer == null || link.peer == frame.strOrNull("peer"))) {
                    dropLink(id)
                    val dev = rawDevices.firstOrNull { it.str("id") == id }
                    if (dev != null && dev.bool("online") == true) scheduleJoin(dev, 1500)
                }
            }
            "ready" -> {
                val id = frame.str("deviceId")
                val link = links[id] ?: return
                if (link.peer != null || link.keys == null) return
                link.peer = frame.str("peer")
                try {
                    val ikm = link.keys!!.agree(frame.str("publicKey"))
                    val cipher = E2ECrypto.channel(ikm, id, link.peer!!, link.nonce!!, frame.str("salt"), "phone")
                    if (!currentSocketOpen || links[id] !== link || link.peer != frame.str("peer")) return
                    link.readyTimer?.cancel()
                    link.cipher = cipher
                } catch (e: Exception) {
                    ws?.close(1008, "crypto agree failed")
                }
            }
            "box" -> {
                val dev = rawDevices.firstOrNull { links[it.str("id")]?.peer == frame.strOrNull("peer") } ?: return
                val id = dev.str("id")
                val cipher = links[id]?.cipher ?: return
                var msg = try { cipher.open(frame) } catch (e: Exception) {
                    ws?.close(1008, "decrypt failed")
                    return
                }
                when (msg.str("type")) {
                    "agent.patch" -> {
                        if (msg.strOrNull("deviceId") == id && dev.obj("snapshot") != null) {
                            val patched = applyPatch(dev.obj("snapshot")!!, msg)
                            val m = LinkedHashMap<String, JsonElement>(patched)
                            m["deviceId"] = JsonPrimitive(id)
                            handleSnapshotLike(JsonObject(m), dev, id)
                        }
                    }
                    "agent.snapshot" -> {
                        if (msg.strOrNull("deviceId") == id) handleSnapshotLike(msg, dev, id)
                    }
                    "agent.session" -> {
                        val session = msg.obj("session")
                        if (session != null && session.strOrNull("deviceId") == id) {
                            val out = LinkedHashMap<String, JsonElement>(msg)
                            out["type"] = JsonPrimitive("server.session")
                            handleInner(JsonObject(out))
                        }
                    }
                    "agent.ack", "agent.error", "agent.stream" -> {
                        val out = LinkedHashMap<String, JsonElement>(msg)
                        out["deviceId"] = JsonPrimitive(id)
                        handleInner(JsonObject(out))
                    }
                }
            }
        }
    }

    private fun handleSnapshotLike(msg: JsonObject, dev: JsonObject, id: String) {
        _syncing.value = false
        val caps = agentCapabilities(msg)
        if (dev.obj("snapshot") == null && caps.delta) {
            sendInner(buildJsonObject { put("type", "phone.subscribe"); put("deviceId", id); put("delta", true) })
        }
        val iid = msg.str("instanceId").ifEmpty { "__default__" }
        val digestKey = "$id|$iid"
        val digest = buildString {
            append(msg.bool("recentUnavailable") == true)
            append('|')
            append(msg.arr("projects")?.toString() ?: "")
            append('|')
            append(msg.arr("recent")?.toString() ?: "")
        }
        if (lastSnapshotDigests[digestKey] == digest && dev.obj("snapshot") != null) {
            return
        }
        lastSnapshotDigests[digestKey] = digest
        val previousProjects = HashMap<String, JsonObject>()
        for (p in dev.arr("projects") ?: emptyList()) (p as? JsonObject)?.let { previousProjects[it.str("id")] = it }

        val projectsOut = JsonArray(
            (msg.arr("projects") ?: JsonArray(emptyList())).mapNotNull { pEl ->
                var p = (pEl as? JsonObject) ?: return@mapNotNull null
                val cached = previousProjects[p.str("id")]
                if (cached != null && p.bool("sessionsLoaded") == false) {
                    val rows = LinkedHashMap<String, JsonElement>()
                    for (s in cached.arr("sessions") ?: emptyList()) (s as? JsonObject)?.let { rows[it.str("id")] = it }
                    for (s in p.arr("sessions") ?: emptyList()) (s as? JsonObject)?.let { rows[it.str("id")] = it }
                    val copy = LinkedHashMap<String, JsonElement>(p)
                    copy["sessions"] = JsonArray(rows.values.toList())
                    p = JsonObject(copy)
                } else {
                    val copy = LinkedHashMap<String, JsonElement>(p)
                    copy["sessions"] = JsonArray((p.arr("sessions") ?: JsonArray(emptyList())).toList())
                    p = JsonObject(copy)
                }
                p
            }
        )
        val capsObj = buildJsonObject {
            put("kind", caps.kind)
            put("cockpit", caps.cockpit)
            put("accountBridge", caps.accountBridge)
            put("agentVersion", caps.agentVersion)
            put("images", caps.images)
            put("receipts", caps.receipts)
            put("projectPaging", caps.projectPaging)
            put("delta", caps.delta)
        }
        val inst = buildJsonObject {
            put("id", iid)
            put("online", true)
            put("projects", projectsOut)
            put("recent", msg.arr("recent") ?: JsonArray(emptyList()))
            if (msg.containsKey("recentUnavailable")) put("recentUnavailable", msg["recentUnavailable"]!!)
        }
        val devMap = LinkedHashMap<String, JsonElement>(dev)
        val existingInstances = (dev.arr("instances") ?: JsonArray(emptyList())).mapNotNull { it as? JsonObject }
        val mergedInstances = existingInstances.filter { it.str("id") != iid }.toMutableList()
        mergedInstances.add(0, inst)
        devMap["snapshot"] = msg
        devMap["agentVersion"] = JsonPrimitive(caps.agentVersion)
        devMap["agentKind"] = JsonPrimitive(caps.kind)
        devMap["capabilities"] = capsObj
        devMap["supportsImages"] = JsonPrimitive(msg.bool("supportsImages") == true)
        devMap["projects"] = projectsOut
        devMap["instances"] = JsonArray(mergedInstances)
        val updatedDev = JsonObject(devMap)
        rawDevices = rawDevices.map { if (it.str("id") == id) updatedDev else it }
        emitState()
        _snapshotSeq.value = _snapshotSeq.value + 1L
        persistCache()
    }

    private fun sendInner(msg: JsonObject) {
        if (msg.strOrNull("type") == "phone.refresh") {
            wsSendJson(buildJsonObject { put("type", "refresh") })
        }
        val targetDevice = msg.strOrNull("deviceId")
        var delivered = 0
        for ((id, link) in links.toMap()) {
            if (targetDevice != null && targetDevice != id) continue
            val cipher = link.cipher ?: continue
            delivered++
            val prev = link.outTail
            link.outTail = scope.async {
                prev.join()
                try {
                    val box = cipher.seal(msg)
                    if (links[id] === link && link.cipher === cipher) {
                        ws?.send(box.toString())
                    }
                } catch (e: Exception) {
                    ws?.close(1011, "encrypt failed")
                }
            }
        }
        val cmdId = msg.strOrNull("commandId")
        if (cmdId != null && delivered == 0) {
            val online = rawDevices.any { (targetDevice == null || it.str("id") == targetDevice) && it.bool("online") == true }
            handleInner(buildJsonObject {
                put("type", "server.error")
                put("commandId", cmdId)
                put("message", if (online) "加密连接正在恢复，请稍后重试" else "电脑未在线或尚未连接，请稍后重试")
            })
        }
    }

    private fun handleInner(msg: JsonObject) {
        when (msg.str("type")) {
            "server.session" -> {
                val cid = msg.strOrNull("commandId")
                val req = cid?.let { pending[it] }
                if (req != null && req.action == "getSession") {
                    req.timeoutJob.cancel()
                    pending.remove(cid)
                    val res = buildJsonObject {
                        put("session", msg.obj("session") ?: JsonObject(emptyMap()))
                        if (cid != null) put("commandId", cid)
                    }
                    req.deferred.complete(res)
                    return
                }
                emitEvent(msg)
            }
            "agent.ack" -> {
                val cid = msg.strOrNull("commandId")
                val req = cid?.let { pending[it] } ?: return
                if (req.action == "getSession") return
                req.timeoutJob.cancel()
                pending.remove(cid)
                req.deferred.complete((msg["result"] as? JsonObject) ?: JsonObject(emptyMap()))
            }
            "agent.error", "server.error" -> {
                val cid = msg.strOrNull("commandId")
                val req = cid?.let { pending[it] }
                if (req != null) {
                    req.timeoutJob.cancel()
                    pending.remove(cid)
                    req.deferred.completeExceptionally(IllegalStateException(msg.str("message").ifEmpty { "操作失败，请重试" }))
                    return
                }
                emitEvent(msg)
            }
            else -> emitEvent(msg)
        }
    }

    private fun rejectAllPending(message: String) {
        val list = pending.values.toList()
        pending.clear()
        for (r in list) {
            r.timeoutJob.cancel()
            r.deferred.completeExceptionally(IllegalStateException(message))
        }
    }

    fun getDevice(deviceId: String): DeviceInfo? = _devices.value.firstOrNull { it.id == deviceId }

    fun rawCommand(
        deviceId: String,
        instanceId: String? = null,
        sessionId: String? = null,
        projectId: String? = null,
        action: String,
        fields: JsonObject = JsonObject(emptyMap()),
        op: String? = null,
        params: JsonObject? = null,
        timeoutMs: Long = 30_000,
    ): CommandCall {
        val id = randomCommandId()
        val deferred = CompletableDeferred<JsonObject>()
        scope.launch {
            if (!currentSocketOpen) {
                deferred.completeExceptionally(IllegalStateException("连接未就绪，正在重连，请稍后重试"))
                return@launch
            }
            val timerJob = scope.launch {
                delay(timeoutMs)
                if (pending.containsKey(id)) {
                    pending.remove(id)
                    deferred.completeExceptionally(IllegalStateException("请求超时，请稍后重试"))
                }
            }
            pending[id] = PendingReq(action, deferred, timerJob)
            deferred.invokeOnCompletion {
                if (deferred.isCancelled) scope.launch { pending.remove(id)?.timeoutJob?.cancel() }
            }
            val inst = instanceId ?: getDevice(deviceId)?.instanceId ?: "__default__"
            val payload = if (action == "accountBridge") {
                buildJsonObject {
                    put("version", 1)
                    put("type", "phone.command")
                    put("commandId", id)
                    put("action", "accountBridge")
                    put("op", op ?: "ping")
                    put("params", params ?: JsonObject(emptyMap()))
                    put("deviceId", deviceId)
                    put("instanceId", inst)
                }
            } else {
                val map = LinkedHashMap<String, JsonElement>()
                map["version"] = JsonPrimitive(1)
                map["type"] = JsonPrimitive("phone.command")
                map["commandId"] = JsonPrimitive(id)
                map["action"] = JsonPrimitive(action)
                map["deviceId"] = JsonPrimitive(deviceId)
                map["instanceId"] = JsonPrimitive(inst)
                if (!projectId.isNullOrEmpty()) map["projectId"] = JsonPrimitive(projectId)
                if (!sessionId.isNullOrEmpty()) map["sessionId"] = JsonPrimitive(sessionId)
                for ((k, v) in fields) map[k] = v
                JsonObject(map)
            }
            sendInner(payload)
        }
        return CommandCall(id, deferred)
    }

    suspend fun call(
        deviceId: String,
        instanceId: String? = null,
        sessionId: String? = null,
        projectId: String? = null,
        action: String,
        fields: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long = 30_000,
    ): JsonObject = rawCommand(deviceId, instanceId, sessionId, projectId, action, fields, timeoutMs = timeoutMs).await()

    suspend fun accountBridge(deviceId: String, op: String, params: JsonObject = JsonObject(emptyMap()), timeoutMs: Long = 40_000): JsonObject {
        val dev = getDevice(deviceId) ?: throw IllegalStateException("所选电脑未在线或尚未同步")
        if (!dev.online) throw IllegalStateException("所选电脑未在线")
        if (!dev.accountBridge) throw IllegalStateException("当前电脑的 Cockpit 版本未内置用量与账号切换功能，请升级到 v1.6.11 及以上")
        return rawCommand(
            deviceId = deviceId, instanceId = dev.instanceId, action = "accountBridge",
            op = op, params = params, timeoutMs = timeoutMs,
        ).await()
    }

    companion object {
        private const val KEY_CACHED_DEVICES = "cached_devices_v1"
        fun promptKey(deviceId: String, sessionId: String): String = "$deviceId|$sessionId"
    }
}
