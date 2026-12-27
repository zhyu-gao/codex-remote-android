package com.codex.remote.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.widget.Toast
import java.io.ByteArrayOutputStream
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codex.remote.net.DeviceInfo
import com.codex.remote.net.RemoteBridge
import com.codex.remote.notify.AppVisibility
import com.codex.remote.notify.Notifier
import com.codex.remote.protocol.*
import com.codex.remote.ui.components.ImageViewerDialog
import com.codex.remote.ui.components.MarkdownText
import com.codex.remote.ui.components.PromptDialog
import com.codex.remote.ui.components.QuickPromptsSheet
import com.codex.remote.ui.components.RemoteBase64Image
import com.codex.remote.ui.components.SwitchAccountDialog
import com.codex.remote.ui.components.VoiceInputButton
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.json.*

data class ChatMsgUi(
    val id: String,
    val role: String,
    val isUser: Boolean,
    val author: String,
    val content: String,
    val imageIds: List<String>,
    val imageUrls: List<String>,
    val pending: Boolean = false,
)

private fun formatPromptNotice(w: String?): String = w ?: ""

class ChatController(
    private val bridge: RemoteBridge,
    val deviceId: String,
    val sessionId: String,
    initialTitle: String,
    private val appContext: Context,
) {
    private data class OptimisticItem(val localId: String, val text: String, val baseCount: Int)
    private val optimisticItems = mutableStateListOf<OptimisticItem>()
    private val confirmedOptimisticIds = HashSet<String>()
    private val draftPrefs = appContext.getSharedPreferences("codex_remote_drafts", Context.MODE_PRIVATE)
    private val draftKey = "draft_" + deviceId + "_" + sessionId
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val buffer = SessionBuffer()
    private val reqMetas = HashMap<String, RequestMeta>()
    private val answeredPrompts = HashSet<String>()
    private val autoShownPrompts = HashSet<String>()
    private var pollJob: Job? = null
    private var closed = false
    private var initialLoaded = false
    private var polling = false
    private var lastSyncAt = 0L

    var sessionTitle by mutableStateOf(initialTitle.ifEmpty { "会话" })
    var online by mutableStateOf(false)
    var loadingInitial by mutableStateOf(true)
    var loadingOlder by mutableStateOf(false)
    var nextCursor by mutableStateOf<String?>(null)
    val messages = mutableStateListOf<ChatMsgUi>()
    private val imageCache = mutableStateMapOf<String, String>()
    var streamText by mutableStateOf("")
    var inputText by mutableStateOf(draftPrefs.getString(draftKey, "") ?: "")
        private set
    var pendingImages by mutableStateOf<List<String>>(emptyList())
        private set

    fun onInputChange(value: String) {
        inputText = value
        draftPrefs.edit().putString(draftKey, value).apply()
    }

    fun addImage(context: Context, uri: Uri) {
        if (pendingImages.size >= 4) { sendStatus = "最多添加 4 张图片"; return }
        try {
            val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
            var bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return
            val scale = minOf(1f, 1024f / maxOf(bmp.width, bmp.height).toFloat())
            if (scale < 1f) {
                bmp = Bitmap.createScaledBitmap(
                    bmp,
                    (bmp.width * scale).toInt().coerceAtLeast(1),
                    (bmp.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
            }
            var dataUrl = ""
            var quality = 85
            while (quality >= 50) {
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val candidate = "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                if (candidate.length <= 1_500_000) { dataUrl = candidate; break }
                quality -= 10
            }
            if (dataUrl.isEmpty()) { sendStatus = "图片过大，请换一张"; return }
            pendingImages = pendingImages + dataUrl
            sendStatus = "已添加 ${pendingImages.size} 张图片"
        } catch (e: Exception) {
            sendStatus = "读取图片失败：${e.message ?: "未知错误"}"
        }
    }

    fun removeImage(index: Int) {
        pendingImages = pendingImages.filterIndexed { i, _ -> i != index }
    }

    private fun imagesField(builder: kotlinx.serialization.json.JsonObjectBuilder) {
        if (pendingImages.isNotEmpty()) {
            builder.put("images", kotlinx.serialization.json.JsonArray(pendingImages.map { kotlinx.serialization.json.JsonPrimitive(it) }))
        }
    }
    var sending by mutableStateOf(false)
    var sendStatus by mutableStateOf("")
    var isRunning by mutableStateOf(false)
    var queued by mutableStateOf<List<JsonObject>>(emptyList())
    var models by mutableStateOf<List<JsonObject>>(emptyList())
    var selectedModelId by mutableStateOf("")
    var efforts by mutableStateOf<List<String>>(emptyList())
    var selectedEffort by mutableStateOf("")
    var access by mutableStateOf("full")
    var promptNotice by mutableStateOf("")
    var prompts by mutableStateOf<List<JsonObject>>(emptyList())
    var latestPrompt by mutableStateOf<JsonObject?>(null)
    var currentTurnId by mutableStateOf("")
    var promptModalPrompt by mutableStateOf<JsonObject?>(null)
    var showUnlockDialog by mutableStateOf<String?>(null)
    var scrollTick by mutableIntStateOf(0)

    var accountLabel by mutableStateOf("自动选择")
    var accountNote by mutableStateOf("仅本会话生效")
    var accountDriver by mutableStateOf("codex")
    var switchModalVisible by mutableStateOf(false)
    var accountBarVisible by mutableStateOf(false)
    private var accountSeq = 0

    fun threadUuid(): String? = threadUuidFromSessionId(sessionId)
    private fun instanceId(): String = bridge.getDevice(deviceId)?.instanceId ?: "__default__"

    fun start() {
        bridge.start()
        scope.launch {
            bridge.devices.collect { list ->
                online = list.firstOrNull { it.id == deviceId }?.online == true
                updateAccountBarVisibility()
                if (bridge.connected.value && !initialLoaded) loadInitial()
            }
        }
        var wasConnected = false
        scope.launch {
            bridge.connected.collect { isConn ->
                if (isConn) {
                    if (!initialLoaded) loadInitial() else if (wasConnected) syncLatest()
                }
                wasConnected = isConn
            }
        }
        scope.launch {
            bridge.events.collect { msg -> onBridgeMessage(msg) }
        }
        pollJob = scope.launch {
            delay(1500)
            while (!closed) {
                pollControls()
                val delayMs = if (isRunning || prompts.isNotEmpty() || latestPrompt != null) 3500L else 6000L
                delay(delayMs)
            }
        }
        updateAccountBarVisibility()
        if (bridge.connected.value) {
            loadInitial()
            refreshAccountBar()
        }
    }

    suspend fun renameSession(newTitle: String): String {
        val name = newTitle.trim()
        if (name.isEmpty()) return "请输入会话标题"
        val res = bridge.rawCommand(
            deviceId, instanceId(), sessionId, action = "renameThread",
            fields = buildJsonObject { put("text", name) }, timeoutMs = 20_000,
        ).await()
        if (res.bool("updated") == true) {
            sessionTitle = name
            return ""
        }
        return "重命名未确认"
    }

    suspend fun archiveSession(): String {
        val res = bridge.rawCommand(
            deviceId, instanceId(), sessionId, action = "archiveThread",
            timeoutMs = 20_000,
        ).await()
        return if (res.bool("archived") == true) "" else "归档未确认"
    }

    suspend fun searchAcrossSessions(keyword: String): List<JsonObject> {
        if (keyword.isBlank()) return emptyList()
        val res = bridge.rawCommand(
            deviceId, instanceId(), "new", action = "searchSessions",
            fields = buildJsonObject { put("text", keyword.trim()) }, timeoutMs = 25_000,
        ).await()
        return (res.arr("matches") ?: JsonArray(emptyList())).mapNotNull { it as? JsonObject }
    }

    fun dispose() {
        closed = true
        pollJob?.cancel()
        scope.cancel()
    }

    private fun onBridgeMessage(msg: JsonObject) {
        if (closed) return
        when (msg.str("type")) {
            "local.appShow" -> {
                if (buffer.detail == null) loadInitial() else syncLatest()
                scope.launch { pollControls() }
                refreshAccountBar()
            }
            "agent.stream" -> {
                if (msg.strOrNull("deviceId") == deviceId && msg.strOrNull("sessionId") == sessionId) {
                    streamText = msg.str("text").ifEmpty { msg.str("activity") }
                }
            }
            "server.session" -> {
                val s = msg.obj("session")
                if (msg.strOrNull("commandId").isNullOrEmpty() && s != null && s.strOrNull("sessionId") == sessionId) {
                    applySessionPayload(s, "", RequestMeta())
                }
            }
        }
    }

    fun loadInitial() {
        buffer.reset()
        loadingInitial = true
        val call = bridge.rawCommand(deviceId, instanceId(), sessionId, action = "getSession", timeoutMs = 25_000)
        buffer.startLive(call.id)
        reqMetas[call.id] = RequestMeta()
        scope.launch {
            try {
                val res = call.await()
                if (closed) return@launch
                loadingInitial = false
                initialLoaded = true
                res.obj("session")?.let { acceptInitial(it) }
            } catch (e: Exception) {
                if (closed) return@launch
                reqMetas.remove(call.id)
                buffer.cancelLive()
                loadingInitial = false
                sendStatus = e.message ?: "加载失败"
            }
        }
    }

    private fun acceptInitial(session: JsonObject) {
        buffer.reset()
        val res = buffer.receivePage(buildJsonObject { put("session", session) }, null)
        if (!res.ignored) renderBuffer(initial = true)
        val title = session.strOrNull("sessionTitle")
        if (!title.isNullOrEmpty()) sessionTitle = title
        if (session.bool("running") != null) isRunning = session.bool("running") == true
        loadMessageImages(session.arr("messages"))
    }

    fun syncLatest() {
        if (!bridge.connected.value || !buffer.canStartLive()) return
        val call = bridge.rawCommand(deviceId, instanceId(), sessionId, action = "getSession", timeoutMs = 25_000)
        buffer.startLive(call.id)
        reqMetas[call.id] = RequestMeta()
        lastSyncAt = System.currentTimeMillis()
        scope.launch {
            try {
                val res = call.await()
                if (closed) return@launch
                val cid = res.strOrNull("commandId") ?: call.id
                val meta = reqMetas.remove(cid) ?: reqMetas.remove(call.id) ?: RequestMeta()
                res.obj("session")?.let { applySessionPayload(it, cid, meta) }
            } catch (e: Exception) {
                reqMetas.remove(call.id)
                buffer.cancelLive()
            }
        }
    }

    fun onLoadOlder() {
        val cursor = buffer.nextCursor ?: return
        if (loadingOlder || !bridge.connected.value) return
        loadingOlder = true
        val fields = buildJsonObject { put("cursor", cursor) }
        val call = bridge.rawCommand(deviceId, instanceId(), sessionId, action = "getSession", fields = fields, timeoutMs = 25_000)
        buffer.startHistory(call.id, cursor)
        val meta = RequestMeta(cursor = cursor, bridge = false)
        reqMetas[call.id] = meta
        scope.launch {
            try {
                val res = call.await()
                if (closed) return@launch
                val cid = res.strOrNull("commandId") ?: call.id
                reqMetas.remove(cid)
                reqMetas.remove(call.id)
                res.obj("session")?.let { applySessionPayload(it, cid, meta) }
            } catch (e: Exception) {
                reqMetas.remove(call.id)
                buffer.cancelHistory()
                loadingOlder = false
                sendStatus = "加载更早消息失败：" + (e.message ?: "")
            }
        }
    }

    private fun fetchBridgePage(cursor: String) {
        if (!bridge.connected.value || cursor.isEmpty()) return
        val call = bridge.rawCommand(deviceId, instanceId(), sessionId, action = "getSession", fields = buildJsonObject { put("cursor", cursor) }, timeoutMs = 25_000)
        buffer.startHistory(call.id, null)
        val meta = RequestMeta(cursor = null, bridge = true)
        reqMetas[call.id] = meta
        scope.launch {
            try {
                val res = call.await()
                if (closed) return@launch
                val cid = res.strOrNull("commandId") ?: call.id
                reqMetas.remove(cid); reqMetas.remove(call.id)
                res.obj("session")?.let { applySessionPayload(it, cid, meta) }
            } catch (e: Exception) {
                reqMetas.remove(call.id)
                buffer.cancelHistory()
            }
        }
    }

    private fun applySessionPayload(session: JsonObject, commandId: String, meta: RequestMeta?) {
        if (closed || session.strOrNull("sessionId") != sessionId) return
        val msg = buildJsonObject {
            put("session", session)
            if (commandId.isNotEmpty()) put("commandId", commandId)
        }
        val res = buffer.receivePage(msg, meta)
        if (res.ignored) return
        if (res.needNextCursor != null) {
            renderBuffer(false)
            fetchBridgePage(res.needNextCursor)
            return
        }
        renderBuffer(false)
        if (res.needSyncLatest) syncLatest()
    }

    private fun renderBuffer(initial: Boolean) {
        val raw = buffer.detail?.arr("messages") ?: emptyList()
        val prevUrls = HashMap<String, List<String>>()
        for (m in messages) if (m.imageUrls.isNotEmpty()) prevUrls[m.id] = m.imageUrls

        // Reconcile optimistic bubbles once the server copy is present.
        for (opt in optimisticItems.toList()) {
            val startIdx = (opt.baseCount - 2).coerceAtLeast(0).coerceAtMost(raw.size)
            val foundOnServer = raw.subList(startIdx, raw.size).any { el ->
                val m = el as? JsonObject
                m != null && m.str("role") == "user" && m.str("content").trim() == opt.text.trim()
            }
            if (foundOnServer) {
                optimisticItems.remove(opt)
                confirmedOptimisticIds.remove(opt.localId)
            }
        }

        val nextList = ArrayList<ChatMsgUi>()
        raw.forEachIndexed { i, el ->
            val m = el as? JsonObject ?: return@forEachIndexed
            val isUser = m.str("role") == "user"
            val id = m.strOrNull("id") ?: i.toString()
            val imageIds = (m.arr("images") ?: JsonArray(emptyList())).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val cachedUrls = imageIds.mapNotNull { imageCache[it] }.filter { it.isNotEmpty() }
            val urls = prevUrls[id] ?: cachedUrls
            nextList.add(
                ChatMsgUi(
                    id = id,
                    role = m.str("role"),
                    isUser = isUser,
                    author = if (isUser) "你" else if (m.str("role") == "assistant") "Codex" else "系统",
                    content = m.str("content"),
                    imageIds = imageIds,
                    imageUrls = urls,
                )
            )
        }
        for (opt in optimisticItems) {
            nextList.add(
                ChatMsgUi(
                    id = opt.localId, role = "user", isUser = true, author = "你",
                    content = opt.text, imageIds = emptyList(), imageUrls = emptyList(),
                    pending = opt.localId !in confirmedOptimisticIds,
                )
            )
        }
        // Incremental diff keeps Compose keys stable and avoids recomposing unchanged messages.
        val common = minOf(messages.size, nextList.size)
        var prefix = 0
        while (prefix < common && messages[prefix] == nextList[prefix]) prefix++
        var suffix = 0
        while (suffix < common - prefix && messages[messages.size - 1 - suffix] == nextList[nextList.size - 1 - suffix]) suffix++
        for (i in messages.size - 1 - suffix downTo prefix) messages.removeAt(i)
        for (i in prefix until nextList.size - suffix) messages.add(i, nextList[i])
        nextCursor = buffer.nextCursor
        loadingOlder = false
        updateLatestPrompt(raw)
        loadMessageImages(raw)
        if (initial) scrollTick++
        maybeAutoShowPrompt()
    }

    private fun updateLatestPrompt(raw: List<kotlinx.serialization.json.JsonElement>) {
        val rawObjs = raw.mapNotNull { it as? JsonObject }
        val last = rawObjs.lastOrNull { (it.arr("questions")?.isNotEmpty() == true) || it.str("role") == "user" }
        val qs = last?.arr("questions")
        if (last != null && qs != null && qs.isNotEmpty()) {
            val tid = last.str("turnId")
            val mid = last.str("id")
            val map = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>(last)
            map["id"] = kotlinx.serialization.json.JsonPrimitive("async-${sessionId}-${tid}-${mid}")
            map["kind"] = kotlinx.serialization.json.JsonPrimitive("questions")
            map["async"] = kotlinx.serialization.json.JsonPrimitive(true)
            latestPrompt = JsonObject(map)
        } else {
            latestPrompt = null
        }
    }

    fun effectivePrompts(): List<JsonObject> {
        val base = prompts.filter { !answeredPrompts.contains(it.str("id")) }
        val lp = latestPrompt
        if (lp != null && !answeredPrompts.contains(lp.str("id")) && base.none { it.str("kind") == "questions" }) {
            return base + lp
        }
        return base
    }

    fun maybeAutoShowPrompt() {
        val eff = effectivePrompts()
        val firstId = eff.firstOrNull()?.str("id")
        if (firstId != null && !autoShownPrompts.contains(firstId) && promptModalPrompt == null) {
            autoShownPrompts.add(firstId)
            promptModalPrompt = eff.first()
        }
    }

    fun retryControls() {
        scope.launch { pollControls() }
    }

    fun refreshAll() {
        if (bridge.connected.value) loadInitial()
        scope.launch { pollControls() }
        refreshAccountBar()
    }

    private fun loadMessageImages(rawMessages: List<kotlinx.serialization.json.JsonElement>?) {
        for (mEl in rawMessages ?: emptyList()) {
            val m = mEl as? JsonObject ?: continue
            for (imgEl in m.arr("images") ?: emptyList()) {
                val imageId = (imgEl as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull ?: continue
                if (imageCache.containsKey(imageId)) continue
                imageCache[imageId] = ""
                scope.launch {
                    try {
                        val res = bridge.rawCommand(deviceId, instanceId(), sessionId, action = "getImage", fields = buildJsonObject { put("imageId", imageId) }, timeoutMs = 30_000).await()
                        val url = res.str("url")
                        if (url.isNotEmpty()) {
                            imageCache[imageId] = url
                            refreshImageUrlsInList()
                        }
                    } catch (_: Exception) {
                        imageCache.remove(imageId)
                    }
                }
            }
        }
    }

    private fun refreshImageUrlsInList() {
        val copy = messages.toList()
        val rebuilt = copy.map { m ->
            val urls = m.imageIds.mapNotNull { imageCache[it] }.filter { it.isNotEmpty() }
            if (urls.isNotEmpty()) m.copy(imageUrls = urls) else m
        }
        messages.clear()
        messages.addAll(rebuilt)
    }

    private fun refreshRunFromSession(s: JsonObject?) {
        val r = s?.bool("running")
        if (r != null) isRunning = r
    }

    suspend fun pollControls() {
        if (polling || closed || !bridge.connected.value) return
        val dev = bridge.getDevice(deviceId)
        if (dev != null && !dev.online) return
        polling = true
        try {
            val result = bridge.rawCommand(deviceId, instanceId(), sessionId, action = "getControls", timeoutMs = 20_000).await()
            if (closed) return
            val ms = (result.arr("models") ?: JsonArray(emptyList())).mapNotNull { it as? JsonObject }
            models = ms
            val modelId = if (selectedModelId.isNotEmpty() && ms.any { (it.strOrNull("id") ?: it.str("name")) == selectedModelId }) selectedModelId else {
                val cur = result.strOrNull("currentModel") ?: ms.firstOrNull { it.bool("isDefault") == true }?.strOrNull("id") ?: ms.firstOrNull()?.let { it.strOrNull("id") ?: it.str("name") } ?: ""
                cur
            }
            selectedModelId = modelId
            val selObj = ms.firstOrNull { (it.strOrNull("id") ?: it.str("name")) == modelId }
            val effs = (selObj?.arr("efforts") ?: JsonArray(emptyList())).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            efforts = effs
            selectedEffort = when {
                selectedEffort.isNotEmpty() && effs.contains(selectedEffort) -> selectedEffort
                effs.contains(result.str("currentEffort")) -> result.str("currentEffort")
                selObj != null && effs.contains(selObj.str("defaultEffort")) -> selObj.str("defaultEffort")
                effs.isNotEmpty() -> effs[0]
                else -> ""
            }
            val rawPrompts = (result.arr("prompts") ?: JsonArray(emptyList())).mapNotNull { it as? JsonObject }
            val filtered = rawPrompts.filter { !answeredPrompts.contains(it.str("id")) }
            prompts = filtered
            bridge.setSessionPrompts(deviceId, sessionId, filtered)
            promptNotice = formatPromptNotice(result.str("warning"))
            maybeAutoShowPrompt()
            val wasRunning = isRunning
            val nowRunning = result.bool("running") ?: (buffer.detail?.bool("running") == true)
            isRunning = nowRunning
            queued = result.arr("queued")?.mapNotNull { it as? JsonObject } ?: emptyList()
            val nextTurnId = result.str("turnId")
            if ((nowRunning || (wasRunning && !nowRunning)) && System.currentTimeMillis() - lastSyncAt > 3500) {
                syncLatest()
            }
            if (currentTurnId.isNotEmpty() && nextTurnId.isNotEmpty() && currentTurnId != nextTurnId) {
                syncLatest()
            }
            currentTurnId = nextTurnId
        } catch (e: Exception) {
            if (!closed) promptNotice = e.message ?: ""
        } finally {
            polling = false
        }
    }

    fun onModelChange(id: String) {
        selectedModelId = id
        scope.launch { pollControls() }
    }

    fun onEffortChange(e: String) { selectedEffort = e }

    fun onSend() {
        val text = inputText.trim()
        val images = pendingImages
        if ((text.isEmpty() && images.isEmpty()) || sending) return
        if (isRunning) { onQueue(); return }
        if (!bridge.connected.value) { sendStatus = "连接未就绪，请稍候"; return }
        val optId = "local-opt-" + System.currentTimeMillis() + "-" + optimisticItems.size
        optimisticItems.add(OptimisticItem(localId = optId, text = text.ifEmpty { "[图片]" }, baseCount = messages.size))
        onInputChange("")
        pendingImages = emptyList()
        renderBuffer(false)
        scrollTick++
        sending = true
        sendStatus = "发送中…"
        val fields = buildJsonObject {
            put("text", text)
            put("access", access)
            if (selectedModelId.isNotEmpty()) put("model", selectedModelId)
            if (selectedEffort.isNotEmpty()) put("effort", selectedEffort)
            imagesField(this)
        }
        val call = bridge.rawCommand(deviceId, instanceId(), sessionId, action = "sendMessage", fields = fields, timeoutMs = 25_000)
        scope.launch {
            try {
                call.await()
                if (closed) return@launch
                sending = false
                confirmedOptimisticIds.add(optId)
                renderBuffer(false)
                sendStatus = "Codex 已接收"
                delay(900)
                syncLatest()
                pollControls()
            } catch (e: Exception) {
                if (closed) return@launch
                sendStatus = "未确认结果，正在核对电脑回执…"
                verifyReceipt(call.id, 0, e.message ?: "发送失败", optId)
            }
        }
    }

    /** Adds the typed message to Codex's follow-up queue (sent after the current turn ends). */
    fun onQueue() {
        val text = inputText.trim()
        if ((text.isEmpty() && pendingImages.isEmpty()) || sending) return
        if (!bridge.connected.value) { sendStatus = "连接未就绪，请稍候"; return }
        val tid = currentTurnId
        if (tid.isEmpty()) {
            sendStatus = "等待运行状态同步，请稍后重试"
            scope.launch { pollControls() }
            return
        }
        sending = true
        sendStatus = "正在加入排队…"
        val fields = buildJsonObject {
            put("turnId", tid)
            put("text", text)
            imagesField(this)
        }
        val call = bridge.rawCommand(deviceId, instanceId(), sessionId, action = "queueMessage", fields = fields, timeoutMs = 25_000)
        scope.launch {
            try {
                call.await()
                if (closed) return@launch
                sending = false
                onInputChange("")
                pendingImages = emptyList()
                sendStatus = "已加入排队，将在当前任务结束后发送"
                delay(400)
                pollControls()
                delay(1500)
                if (sendStatus.startsWith("已加入排队")) sendStatus = ""
            } catch (e: Exception) {
                if (closed) return@launch
                sending = false
                sendStatus = "排队未确认：" + (e.message ?: "请稍后重试")
                pollControls()
            }
        }
    }

    /** Steers the running turn immediately with the typed message. */
    fun onSteer() {
        val text = inputText.trim()
        if ((text.isEmpty() && pendingImages.isEmpty()) || sending) return
        if (!bridge.connected.value) { sendStatus = "连接未就绪，请稍候"; return }
        val tid = currentTurnId
        if (tid.isEmpty()) {
            sendStatus = "等待运行状态同步，请稍后重试"
            scope.launch { pollControls() }
            return
        }
        sending = true
        sendStatus = "正在插入当前任务…"
        val fields = buildJsonObject {
            put("turnId", tid)
            put("text", text)
            imagesField(this)
        }
        val call = bridge.rawCommand(deviceId, instanceId(), sessionId, action = "steerMessage", fields = fields, timeoutMs = 25_000)
        scope.launch {
            try {
                call.await()
                if (closed) return@launch
                sending = false
                onInputChange("")
                pendingImages = emptyList()
                sendStatus = "已插入当前任务"
                delay(800)
                syncLatest()
                pollControls()
            } catch (e: Exception) {
                if (closed) return@launch
                sending = false
                sendStatus = "插入未确认：" + (e.message ?: "请稍后重试")
                pollControls()
            }
        }
    }

    fun onRemoveQueued(queueId: String) {
        if (queueId.isEmpty()) return
        scope.launch {
            try {
                val fields = buildJsonObject {
                    put("queueId", queueId)
                    if (currentTurnId.isNotEmpty()) put("turnId", currentTurnId)
                }
                bridge.rawCommand(deviceId, instanceId(), sessionId, action = "removeQueued", fields = fields, timeoutMs = 20_000).await()
                if (closed) return@launch
                queued = queued.filter { it.str("id") != queueId }
                sendStatus = "已移除排队消息"
                delay(600)
                pollControls()
            } catch (e: Exception) {
                if (closed) return@launch
                sendStatus = "移除失败：" + (e.message ?: "请重试")
                pollControls()
            }
        }
    }

    private fun markOptimisticFailed(optId: String) {
        val item = optimisticItems.firstOrNull { it.localId == optId } ?: return
        optimisticItems.remove(item)
        confirmedOptimisticIds.remove(optId)
        renderBuffer(false)
        if (inputText.isBlank()) onInputChange(item.text)
    }

    private fun verifyReceipt(receiptId: String, attempt: Int, fallback: String, optId: String? = null) {
        if (closed) return
        scope.launch {
            try {
                val status = bridge.rawCommand(deviceId, instanceId(), sessionId, action = "checkReceipt", fields = buildJsonObject { put("receiptId", receiptId) }, timeoutMs = 20_000).await()
                when (status.strOrNull("state")) {
                    "accepted" -> {
                        sending = false
                        onInputChange("")
                        if (optId != null) confirmedOptimisticIds.add(optId)
                        renderBuffer(false)
                        sendStatus = "已确认电脑接收"
                        delay(700)
                        syncLatest()
                    }
                    "working" -> {
                        if (attempt < 4) { delay(2500); verifyReceipt(receiptId, attempt + 1, fallback, optId) }
                        else askUnlockSend("未找到明确回执，请先核对会话最新记录，确认未发送成功后再重试（避免重复执行）。", optId)
                    }
                    else -> askUnlockSend("未找到明确回执，请核对会话记录后决定是否重发。", optId)
                }
            } catch (e: Exception) {
                if (attempt < 2) { delay(2500); verifyReceipt(receiptId, attempt + 1, fallback, optId) }
                else askUnlockSend(fallback.ifEmpty { "发送结果未知，请先查看会话记录核对是否已发送。" }, optId)
            }
        }
    }

    private fun askUnlockSend(content: String, optId: String? = null) {
        sending = false
        sendStatus = "待核对"
        if (optId != null) markOptimisticFailed(optId)
        showUnlockDialog = content
    }

    fun onStopRun() {
        val tid = currentTurnId
        if (tid.isEmpty()) return
        scope.launch {
            try {
                bridge.rawCommand(deviceId, instanceId(), sessionId, action = "stopRun", fields = buildJsonObject { put("turnId", tid) }, timeoutMs = 25_000).await()
                sendStatus = "已请求停止"
                delay(1500)
                pollControls()
            } catch (e: Exception) {
                sendStatus = e.message ?: "停止失败"
            }
        }
    }

    fun onPromptReplied(promptId: String) {
        answeredPrompts.add(promptId)
        promptModalPrompt = null
        prompts = prompts.filter { it.str("id") != promptId }
        bridge.setSessionPrompts(deviceId, sessionId, prompts)
        sendStatus = "审批已提交"
        scope.launch {
            delay(400)
            maybeAutoShowPrompt()
        }
        scope.launch { delay(1200); pollControls() }
    }

    private fun updateAccountBarVisibility() {
        val vis = threadUuid() != null
        if (vis != accountBarVisible) {
            accountBarVisible = vis
            if (vis) refreshAccountBar()
        }
    }

    fun refreshAccountBar() {
        val tid = threadUuid() ?: return
        val dev = bridge.getDevice(deviceId)
        if (dev == null || !dev.online) { accountNote = "电脑离线"; return }
        if (!dev.accountBridge) { accountNote = "需升级 Cockpit"; return }
        val seq = ++accountSeq
        scope.launch {
            try {
                val res = bridge.accountBridge(
                    deviceId, "overview",
                    params = buildJsonObject { put("onlyAccounts", true); put("threadId", tid); put("driver", accountDriver); put("page", 0) },
                    timeoutMs = 30_000,
                )
                if (seq != accountSeq || closed) return@launch
                val acc = res.obj("accounts")
                val sel = acc?.obj("accountChoice")?.obj("selected")
                val reason = acc?.str("unavailableReason") ?: ""
                accountLabel = sel?.str("name")?.ifEmpty { "已选账号" } ?: "自动选择"
                accountNote = when {
                    acc?.bool("available") == false && (reason == "binding_changed" || reason == "service_unavailable") -> "未走本地号池"
                    acc?.bool("available") == false -> "状态未刷新"
                    else -> "仅本会话生效"
                }
            } catch (e: Exception) {
                if (seq == accountSeq && !closed) accountNote = "点击重试"
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    bridge: RemoteBridge,
    deviceId: String,
    sessionId: String,
    title: String,
    onBack: () -> Unit,
    onOpenUsage: (threadUuid: String) -> Unit,
    onOpenSession: (deviceId: String, sessionId: String, title: String) -> Unit = { _, _, _ -> },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember(deviceId, sessionId) { ChatController(bridge, deviceId, sessionId, title, context.applicationContext) }
    DisposableEffect(deviceId, sessionId) {
        controller.start()
        val key = AppVisibility.key(deviceId, sessionId)
        AppVisibility.visibleChatKey = key
        Notifier.clearSessionNotifications(context, deviceId, sessionId)
        onDispose {
            if (AppVisibility.visibleChatKey == key) AppVisibility.visibleChatKey = null
            controller.dispose()
        }
    }

    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current

    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount == 0 || lastVisible >= info.totalItemsCount - 3
        }
    }

    // Scrolling through history hides the keyboard (common chat habit).
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) focusManager.clearFocus()
    }

    var unreadWhileAway by remember { mutableIntStateOf(0) }
    var prevLastMsgId by remember { mutableStateOf<String?>(null) }
    var prevMsgCount by remember { mutableIntStateOf(0) }
    val lastMsgId = controller.messages.lastOrNull()?.id
    LaunchedEffect(lastMsgId, controller.messages.size, isNearBottom) {
        if (isNearBottom) {
            unreadWhileAway = 0
        } else if (prevLastMsgId != null && lastMsgId != null && lastMsgId != prevLastMsgId) {
            val delta = controller.messages.size - prevMsgCount
            if (delta in 1..3) unreadWhileAway += delta
        }
        prevLastMsgId = lastMsgId
        prevMsgCount = controller.messages.size
    }

    LaunchedEffect(controller.scrollTick) {
        val count = listState.layoutInfo.totalItemsCount
        if (count > 0) {
            try { listState.scrollToItem(count - 1) } catch (_: Exception) {}
        }
    }

    LaunchedEffect(isNearBottom) {
        snapshotFlow { Pair(controller.messages.size, controller.streamText.length) }.collect {
            if (isNearBottom) {
                val count = listState.layoutInfo.totalItemsCount
                if (count > 0) {
                    try { listState.scrollToItem(count - 1) } catch (_: Exception) {}
                }
            }
        }
    }

    var viewerUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var viewerIndex by remember { mutableIntStateOf(0) }
    var confirmFullAccess by remember { mutableStateOf(false) }
    var modelMenuOpen by remember { mutableStateOf(false) }
    var effortMenuOpen by remember { mutableStateOf(false) }
    var quickSheetOpen by remember { mutableStateOf(false) }
    var toolsExpanded by remember { mutableStateOf(false) }
    var messageMenuFor by remember { mutableStateOf<String?>(null) }
    var sessionMenuOpen by remember { mutableStateOf(false) }
    var renameDialog by remember { mutableStateOf(false) }
    var renameInput by remember { mutableStateOf("") }
    var confirmArchive by remember { mutableStateOf(false) }
    var fullSearchOpen by remember { mutableStateOf(false) }
    var fullSearchQuery by remember { mutableStateOf("") }
    var fullSearchHits by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var fullSearchBusy by remember { mutableStateOf(false) }
    var fullSearchError by remember { mutableStateOf("") }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        for (u in uris.take(4)) controller.addImage(context, u)
    }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchPos by remember { mutableIntStateOf(0) }
    var highlightMsgId by remember { mutableStateOf<String?>(null) }
    val channelOk by bridge.connected.collectAsStateWithLifecycle()
    val reconnecting by bridge.reconnecting.collectAsStateWithLifecycle()

    val searchHits = remember(searchQuery, controller.messages) {
        val q = searchQuery.trim()
        if (q.isEmpty()) emptyList()
        else controller.messages.indices.filter { i ->
            val m = controller.messages[i]
            m.content.contains(q, ignoreCase = true) || m.author.contains(q, ignoreCase = true)
        }
    }

    fun goSearch(delta: Int) {
        if (searchHits.isEmpty()) return
        searchPos = (searchPos + delta + searchHits.size) % searchHits.size
        val idx = searchHits[searchPos]
        val header = (if (controller.nextCursor != null) 1 else 0) +
            (if (controller.loadingInitial && controller.messages.isEmpty()) 1 else 0)
        highlightMsgId = controller.messages[idx].id
        focusManager.clearFocus()
        scope.launch {
            try { listState.scrollToItem(header + idx) } catch (_: Exception) {}
        }
    }

    LaunchedEffect(searchHits) {
        if (searchHits.isNotEmpty()) {
            searchPos = 0
            goSearch(0)
        } else {
            highlightMsgId = null
        }
    }

    Scaffold(
        topBar = {
            Column(modifier = Modifier.background(HeaderSoftGradient)) {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(HeroGradient),
                                contentAlignment = Alignment.Center,
                            ) { Text("C", fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Bold) }
                            Spacer(Modifier.width(9.dp))
                            Column {
                                Text(controller.sessionTitle, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 1.dp)) {
                                    Box(Modifier.size(6.dp).background(if (controller.online) SuccessGreen else if (reconnecting) WarnAmber else Color(0xFF94A3B8), CircleShape))
                                    Spacer(Modifier.width(5.dp))
                                    val devName = bridge.getDevice(deviceId)?.name ?: ""
                                    val statusText = when {
                                        !channelOk && reconnecting -> "连接中断，正在自动重连…"
                                        !channelOk -> "连接未就绪，点右上角刷新"
                                        controller.online -> listOf(devName, "在线", "仅本会话生效").filter { it.isNotEmpty() }.joinToString(" · ")
                                        else -> "$devName · 电脑离线或连接中…"
                                    }
                                    val statusColor = when {
                                        !channelOk && reconnecting -> WarnAmber
                                        controller.online -> SuccessGreen
                                        else -> TextMuted
                                    }
                                    Text(statusText, fontSize = 11.sp, color = statusColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = PrimaryBlue) } },
                    actions = {
                        Box {
                            Surface(shape = PillShape, color = StatusSlateBg, modifier = Modifier.clickable { sessionMenuOpen = true }) {
                                Text("会话 ▾", color = TextMain, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                            DropdownMenu(expanded = sessionMenuOpen, onDismissRequest = { sessionMenuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("搜正文（跨会话）", fontSize = 13.sp) },
                                    onClick = { sessionMenuOpen = false; fullSearchOpen = true; fullSearchError = "" },
                                )
                                DropdownMenuItem(
                                    text = { Text("重命名会话", fontSize = 13.sp) },
                                    onClick = { sessionMenuOpen = false; renameInput = controller.sessionTitle; renameDialog = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("归档会话", fontSize = 13.sp, color = DangerRed) },
                                    onClick = { sessionMenuOpen = false; confirmArchive = true },
                                )
                            }
                        }
                        Spacer(Modifier.width(3.dp))
                        Surface(shape = PillShape, color = StatusSlateBg, modifier = Modifier.clickable {
                            searchOpen = !searchOpen
                            if (!searchOpen) highlightMsgId = null
                        }) {
                            Text("查找", color = TextMain, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                        Spacer(Modifier.width(3.dp))
                        Surface(shape = PillShape, color = StatusSlateBg, modifier = Modifier.clickable {
                            SessionExport.share(context, controller.sessionTitle, controller.messages)
                        }) {
                            Text("导出", color = TextMain, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                        Spacer(Modifier.width(3.dp))
                        if (controller.threadUuid() != null) {
                            Surface(shape = PillShape, color = StatusBlueBg, border = BorderStroke(1.dp, StatusBlueBorder), modifier = Modifier.clickable { onOpenUsage(controller.threadUuid()!!) }) {
                                Text("用量", color = PrimaryBlue, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                            }
                            Spacer(Modifier.width(3.dp))
                        }
                        IconButton(onClick = { controller.refreshAll() }) { Icon(Icons.Filled.Refresh, contentDescription = "刷新", tint = PrimaryBlue) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
                if (searchOpen) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it; searchPos = 0 },
                            placeholder = { Text("查找消息内容…", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = PillShape,
                        )
                        Text(
                            if (searchQuery.isBlank()) "" else "${if (searchHits.isEmpty()) 0 else searchPos + 1}/${searchHits.size}",
                            fontSize = 11.sp, color = TextMuted,
                        )
                        TextButton(onClick = { goSearch(-1) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("↑", fontSize = 14.sp, color = PrimaryBlue) }
                        TextButton(onClick = { goSearch(1) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("↓", fontSize = 14.sp, color = PrimaryBlue) }
                        TextButton(onClick = { searchOpen = false; searchQuery = ""; highlightMsgId = null }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("关闭", fontSize = 11.5.sp, color = TextMuted) }
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = BorderLight)
            }
        },
        bottomBar = {
            Surface(color = CardWhite, shadowElevation = 8.dp) {
                Column(
                    modifier = Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    if (controller.sendStatus.isNotEmpty()) {
                        Text(controller.sendStatus, fontSize = 11.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val effPrompts = controller.effectivePrompts()
                    if (controller.promptNotice.isNotEmpty() && effPrompts.isEmpty()) {
                        Surface(
                            color = Color(0xFFFFF7ED),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFED7AA)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                                Text("审批读取提示", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF9A3412))
                                Spacer(Modifier.height(2.dp))
                                Text(controller.promptNotice, fontSize = 12.sp, color = Color(0xFF7C2D12), maxLines = 4)
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    TextButton(onClick = { controller.retryControls() }, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
                                        Text("重试读取审批", fontSize = 12.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium)
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text("后台读取需电脑端 Cockpit 1.6.12+", fontSize = 10.5.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    if (effPrompts.isNotEmpty()) {
                        Surface(
                            shape = InnerCardShape,
                            color = StatusAmberBg,
                            border = BorderStroke(1.dp, StatusAmberBorder),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { controller.promptModalPrompt = effPrompts.first() },
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                Box(Modifier.size(8.dp).background(Color(0xFFF59E0B), CircleShape))
                                Spacer(Modifier.width(8.dp))
                                Text("查看待处理审批/回答（${effPrompts.size}）", fontSize = 13.sp, color = Color(0xFF92400E), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Text("去处理 ›", fontSize = 12.sp, color = StatusAmberText, fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    // Account switch bar (expanded view only; collapsed view keeps a compact chip)
                    if (toolsExpanded && controller.accountBarVisible) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Surface(
                                shape = RoundedCornerShape(99.dp), color = Color(0xFFEFF6FF),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFBFDBFE)),
                                modifier = Modifier.weight(1f, fill = false).clickable {
                                    if (controller.accountNote == "点击重试" || controller.accountNote == "未走本地号池") controller.refreshAccountBar()
                                    controller.switchModalVisible = true
                                },
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)) {
                                    Text("切换账号", fontSize = 12.sp, color = PrimaryBlue, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.width(6.dp))
                                    Text(controller.accountLabel, fontSize = 12.5.sp, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 120.dp))
                                    Text(" ▾", fontSize = 11.sp, color = TextMuted)
                                }
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(controller.accountNote, fontSize = 10.5.sp, color = TextMuted, maxLines = 1, modifier = Modifier.weight(1f, fill = false), overflow = TextOverflow.Ellipsis)
                        }
                    }

                    // Controls row (pill chips; compact by default to save keyboard space)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box {
                            val modelLabel = controller.models.firstOrNull { (it.strOrNull("id") ?: it.str("name")) == controller.selectedModelId }
                                ?.let { it.str("name").ifEmpty { it.str("id") } } ?: "模型"
                            Surface(
                                shape = RoundedCornerShape(99.dp),
                                color = Color(0xFFEFF6FF),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFDBEAFE)),
                                modifier = Modifier.clickable(enabled = !controller.isRunning) { modelMenuOpen = true },
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp)) {
                                    Text(modelLabel, fontSize = 11.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 76.dp))
                                    Text(" ▾", fontSize = 10.sp, color = PrimaryBlue)
                                }
                            }
                            DropdownMenu(expanded = modelMenuOpen, onDismissRequest = { modelMenuOpen = false }) {
                                for (m in controller.models) {
                                    val mid = m.strOrNull("id") ?: m.str("name")
                                    val label = m.str("name").ifEmpty { mid }
                                    DropdownMenuItem(
                                        text = { Text(label, fontSize = 13.sp, color = if (mid == controller.selectedModelId) PrimaryBlue else TextMain) },
                                        onClick = { modelMenuOpen = false; controller.onModelChange(mid) },
                                    )
                                }
                            }
                        }
                        if (toolsExpanded && controller.efforts.isNotEmpty()) {
                            Box {
                                Surface(
                                    shape = RoundedCornerShape(99.dp),
                                    color = Color(0xFFF1F5F9),
                                    modifier = Modifier.clickable { effortMenuOpen = true },
                                ) {
                                    Text(effortLabel(controller.selectedEffort), fontSize = 11.sp, color = TextMuted, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp))
                                }
                                DropdownMenu(expanded = effortMenuOpen, onDismissRequest = { effortMenuOpen = false }) {
                                    for (e in controller.efforts) {
                                        DropdownMenuItem(text = { Text(effortLabel(e), fontSize = 13.sp) }, onClick = { effortMenuOpen = false; controller.onEffortChange(e) })
                                    }
                                }
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = if (controller.access == "full") Color(0xFFFEF3C7) else Color(0xFFF1F5F9),
                            modifier = Modifier.clickable {
                                if (controller.access == "full") controller.access = "ask" else confirmFullAccess = true
                            },
                        ) {
                            Text(
                                if (controller.access == "full") "完全访问" else "需确认",
                                fontSize = 11.sp, fontWeight = FontWeight.Medium,
                                color = if (controller.access == "full") Color(0xFFB45309) else TextMuted,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                            )
                        }
                        if (!toolsExpanded && controller.accountBarVisible) {
                            Surface(
                                shape = RoundedCornerShape(99.dp),
                                color = Color(0xFFEFF6FF),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFBFDBFE)),
                                modifier = Modifier.clickable { controller.switchModalVisible = true },
                            ) {
                                Text("切号", fontSize = 11.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp))
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        if (controller.isRunning) {
                            Surface(
                                shape = RoundedCornerShape(99.dp),
                                color = Color(0xFFFEE2E2),
                                modifier = Modifier.clickable { controller.onStopRun() },
                            ) {
                                Text("■ 停止", fontSize = 11.sp, color = DangerRed, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp))
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = Color(0xFFF1F5F9),
                            modifier = Modifier.clickable { toolsExpanded = !toolsExpanded },
                        ) {
                            Text(if (toolsExpanded) "▴ 收起" else "▾ 更多", fontSize = 11.sp, color = TextMuted, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp))
                        }
                    }

                    if (controller.queued.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("排队中", fontSize = 10.5.sp, color = WarnAmber, fontWeight = FontWeight.Medium)
                            for (q in controller.queued) {
                                val qid = q.str("id")
                                val qtext = q.str("text").ifEmpty { "附件" }
                                Surface(
                                    shape = RoundedCornerShape(99.dp),
                                    color = Color(0xFFFFF7ED),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFED7AA)),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 9.dp, end = 2.dp, top = 1.dp, bottom = 1.dp)) {
                                        Text(qtext, fontSize = 11.5.sp, color = Color(0xFF9A3412), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 140.dp))
                                        Text(
                                            "×", fontSize = 14.sp, color = Color(0xFFB45309), fontWeight = FontWeight.Bold,
                                            modifier = Modifier.clickable { controller.onRemoveQueued(qid) }.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (controller.pendingImages.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            controller.pendingImages.forEachIndexed { idx, url ->
                                Box(modifier = Modifier.size(58.dp).clip(RoundedCornerShape(10.dp))) {
                                    RemoteBase64Image(url, onClick = { viewerUrls = controller.pendingImages; viewerIndex = idx })
                                    Box(
                                        modifier = Modifier.size(18.dp).align(Alignment.TopEnd).clip(CircleShape)
                                            .background(Color(0xCC0F172A)).clickable { controller.removeImage(idx) },
                                        contentAlignment = Alignment.Center,
                                    ) { Text("×", fontSize = 12.sp, color = Color.White) }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    // Input row
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier.size(46.dp).clip(RoundedCornerShape(14.dp))
                                .background(BrandButtonGradient)
                                .clickable { quickSheetOpen = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("快捷", fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = StatusSlateBg,
                            modifier = Modifier.size(46.dp).clickable { imagePicker.launch("image/*") },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("图", fontSize = 14.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium)
                            }
                        }
                        VoiceInputButton { spoken ->
                            val sep = if (controller.inputText.isBlank()) "" else " "
                            controller.onInputChange(controller.inputText + sep + spoken)
                        }
                        OutlinedTextField(
                            value = controller.inputText,
                            onValueChange = { controller.onInputChange(it) },
                            placeholder = { Text(if (controller.isRunning) "追加消息：排队或插入" else "继续对话…", fontSize = 14.sp, color = Color(0xFF94A3B8)) },
                            modifier = Modifier.weight(1f).heightIn(min = 46.dp, max = 150.dp),
                            shape = RoundedCornerShape(23.dp),
                            maxLines = 5,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PrimaryBlue,
                                unfocusedBorderColor = BorderLight,
                                focusedContainerColor = Color.White,
                                unfocusedContainerColor = Color.White,
                                cursorColor = PrimaryBlue,
                                focusedTextColor = TextMain,
                                unfocusedTextColor = TextMain,
                            ),
                        )
                        val canSubmit = (controller.inputText.trim().isNotEmpty() || controller.pendingImages.isNotEmpty()) && !controller.sending
                        if (controller.isRunning) {
                            OutlinedButton(
                                onClick = { controller.onSteer() },
                                enabled = canSubmit,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(46.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, if (canSubmit) PrimaryBlue else Color(0xFFE2E8F0)),
                            ) {
                                Text("插入", fontSize = 12.5.sp, color = if (canSubmit) PrimaryBlue else Color(0xFF94A3B8), fontWeight = FontWeight.SemiBold)
                            }
                            Button(
                                onClick = { controller.onQueue() },
                                enabled = canSubmit,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier.height(46.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = PrimaryBlue,
                                    contentColor = Color.White,
                                    disabledContainerColor = Color(0xFFE2E8F0),
                                    disabledContentColor = Color(0xFF94A3B8),
                                ),
                            ) {
                                Text(if (controller.sending) "…" else "排队", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            Box(
                                modifier = Modifier.size(46.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (canSubmit) BrandButtonGradient else Brush.linearGradient(listOf(Color(0xFFE2E8F0), Color(0xFFE2E8F0))))
                                    .clickable(enabled = canSubmit) { controller.onSend() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Send, contentDescription = "发送", tint = if (canSubmit) Color.White else Color(0xFF94A3B8), modifier = Modifier.size(19.dp))
                            }
                        }
                    }
                }
            }
        },
        containerColor = BgLight,
    ) { inner ->
        Box(modifier = Modifier.fillMaxSize().padding(inner)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (controller.nextCursor != null) {
                item(key = "load-older") {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        OutlinedButton(onClick = { controller.onLoadOlder() }, enabled = !controller.loadingOlder) {
                            Text(if (controller.loadingOlder) "加载中…" else "加载更早消息", fontSize = 12.sp)
                        }
                    }
                }
            }

            if (controller.loadingInitial && controller.messages.isEmpty()) {
                item(key = "loading-init") {
                    Row(modifier = Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("正在加载会话…", color = TextMuted, fontSize = 13.sp)
                    }
                }
            }

            items(count = controller.messages.size, key = { controller.messages[it].id }) { idx ->
                val m = controller.messages[idx]
                val onQuote: (String) -> Unit = { text ->
                    val snippet = text.take(80).replace("\n", " ")
                    val prefix = "引用「$snippet」：\n"
                    controller.onInputChange(prefix + controller.inputText)
                }
                if (m.isUser) {
                    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                        Box(modifier = Modifier.fillMaxWidth(0.9f)) {
                            Surface(
                                color = Color.Transparent,
                                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp),
                                border = if (highlightMsgId == m.id) androidx.compose.foundation.BorderStroke(2.dp, WarnAmber)
                                    else androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFC7DBFF)),
                                modifier = Modifier.fillMaxWidth()
                                    .background(UserBubbleGradient, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp))
                                    .pointerInput(m.id) {
                                        detectTapGestures(onLongPress = { messageMenuFor = m.id })
                                    },
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
                                    MarkdownText(m.content, isUser = true)
                                    MessageImages(m.imageUrls) { urls, i -> viewerUrls = urls; viewerIndex = i }
                                }
                            }
                            MessageActionMenu(
                                expanded = messageMenuFor == m.id,
                                content = m.content,
                                onDismiss = { messageMenuFor = null },
                                onQuote = onQuote,
                            )
                        }
                        if (m.pending) {
                            Text("发送中…", fontSize = 10.5.sp, color = WarnAmber, modifier = Modifier.padding(end = 4.dp, top = 3.dp))
                        }
                    }
                } else {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            color = CardWhite,
                            shape = RoundedCornerShape(16.dp),
                            border = if (highlightMsgId == m.id) androidx.compose.foundation.BorderStroke(2.dp, WarnAmber) else SoftBorder,
                            shadowElevation = 1.dp,
                            modifier = Modifier.fillMaxWidth().pointerInput(m.id) {
                                detectTapGestures(onLongPress = { messageMenuFor = m.id })
                            },
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier.size(22.dp).clip(RoundedCornerShape(7.dp)).background(HeroGradient),
                                        contentAlignment = Alignment.Center,
                                    ) { Text("C", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Bold) }
                                    Spacer(Modifier.width(8.dp))
                                    Text(m.author, fontSize = 12.sp, color = TextMuted, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    Text("长按更多", fontSize = 9.5.sp, color = Color(0xFFB6C2D2))
                                }
                                Spacer(Modifier.height(4.dp))
                                MarkdownText(m.content, isUser = false)
                                MessageImages(m.imageUrls) { urls, i -> viewerUrls = urls; viewerIndex = i }
                            }
                        }
                        MessageActionMenu(
                            expanded = messageMenuFor == m.id,
                            content = m.content,
                            onDismiss = { messageMenuFor = null },
                            onQuote = onQuote,
                        )
                    }
                }
            }

            if (controller.streamText.isNotEmpty()) {
                item(key = "stream-live") {
                    Surface(
                        color = CardWhite,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, Color(0xFFC7DBFF)),
                        modifier = Modifier.fillMaxWidth().softCardShadow(2.dp),
                    ) {
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().background(StatusBlueBg).padding(horizontal = 13.dp, vertical = 7.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.8.dp, color = PrimaryBlue)
                                Spacer(Modifier.width(7.dp))
                                Text("Codex 正在输出…", fontSize = 12.sp, color = PrimaryBlue, fontWeight = FontWeight.SemiBold)
                            }
                            Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
                                MarkdownText(controller.streamText)
                            }
                        }
                    }
                }
            }
        }

        if (!isNearBottom) {
            Surface(
                shape = RoundedCornerShape(99.dp), color = CardWhite, shadowElevation = 6.dp,
                border = androidx.compose.foundation.BorderStroke(1.dp, BorderLight),
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 12.dp).clickable {
                    scope.launch {
                        val last = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                        try { listState.animateScrollToItem(last) } catch (_: Exception) {}
                    }
                },
            ) {
                Text(
                    if (unreadWhileAway > 0) "↓ 新消息（$unreadWhileAway）" else "↓ 回到底部",
                    fontSize = 12.5.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        }
    }

    if (quickSheetOpen) {
        QuickPromptsSheet(
            onPick = { controller.onInputChange(it) },
            onDismiss = { quickSheetOpen = false },
        )
    }

    if (viewerUrls.isNotEmpty()) {
        ImageViewerDialog(viewerUrls, viewerIndex) { viewerUrls = emptyList() }
    }

    val tid = controller.threadUuid()
    if (controller.switchModalVisible && tid != null) {
        SwitchAccountDialog(
            bridge = bridge, deviceId = deviceId, threadId = tid,
            sessionTitle = controller.sessionTitle, initialDriver = controller.accountDriver,
            onDismiss = { controller.switchModalVisible = false },
            onSwitched = { label ->
                controller.accountLabel = label
                controller.accountNote = "仅本会话生效"
            },
        )
    }

    controller.promptModalPrompt?.let { p ->
        PromptDialog(
            prompt = p, bridge = bridge, deviceId = deviceId, instanceId = bridge.getDevice(deviceId)?.instanceId ?: "__default__",
            sessionId = sessionId, currentTurnId = controller.currentTurnId.ifEmpty { null }, isRunning = controller.isRunning,
            onReplied = { controller.onPromptReplied(it) },
            onDismissLocal = { controller.promptModalPrompt = null },
        )
    }

    if (confirmFullAccess) {
        AlertDialog(
            onDismissRequest = { confirmFullAccess = false },
            title = { Text("切换为完全访问？") },
            text = { Text("完全访问可访问电脑文件和网络，操作可能无需确认。确定切换当前会话权限为完全访问吗？") },
            confirmButton = { TextButton(onClick = { confirmFullAccess = false; controller.access = "full" }) { Text("确定", color = WarnAmber) } },
            dismissButton = { TextButton(onClick = { confirmFullAccess = false }) { Text("取消") } },
        )
    }

    controller.showUnlockDialog?.let { msg ->
        AlertDialog(
            onDismissRequest = { controller.showUnlockDialog = null },
            title = { Text("请核对发送结果") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { controller.showUnlockDialog = null }) { Text("知道了") } },
        )
    }

    if (renameDialog) {
        var renameError by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { renameDialog = false },
            title = { Text("重命名会话", color = TextMain) },
            text = {
                Column {
                    OutlinedTextField(value = renameInput, onValueChange = { renameInput = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (renameError.isNotEmpty()) Text(renameError, fontSize = 12.sp, color = DangerRed, modifier = Modifier.padding(top = 6.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val err = controller.renameSession(renameInput)
                        if (err.isEmpty()) {
                            renameDialog = false
                            Toast.makeText(context, "已重命名", Toast.LENGTH_SHORT).show()
                        } else renameError = err
                    }
                }) { Text("保存", color = PrimaryBlue) }
            },
            dismissButton = { TextButton(onClick = { renameDialog = false }) { Text("取消") } },
        )
    }

    if (confirmArchive) {
        AlertDialog(
            onDismissRequest = { confirmArchive = false },
            title = { Text("归档会话？", color = TextMain) },
            text = { Text("归档后该会话将从当前列表中隐藏，可在电脑端恢复。", color = TextMain) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val err = controller.archiveSession()
                        confirmArchive = false
                        if (err.isEmpty()) {
                            Toast.makeText(context, "已归档", Toast.LENGTH_SHORT).show()
                            onBack()
                        } else Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                    }
                }) { Text("归档", color = DangerRed) }
            },
            dismissButton = { TextButton(onClick = { confirmArchive = false }) { Text("取消") } },
        )
    }

    if (fullSearchOpen) {
        AlertDialog(
            onDismissRequest = { if (!fullSearchBusy) fullSearchOpen = false },
            title = { Text("搜正文（跨会话）", color = TextMain) },
            text = {
                Column {
                    OutlinedTextField(
                        value = fullSearchQuery, onValueChange = { fullSearchQuery = it },
                        placeholder = { Text("输入关键词…", fontSize = 12.sp) },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    if (fullSearchBusy) {
                        Spacer(Modifier.height(10.dp))
                        Text("正在搜索电脑上的会话…", fontSize = 12.sp, color = TextMuted)
                    }
                    if (fullSearchError.isNotEmpty()) {
                        Text(fullSearchError, fontSize = 12.sp, color = DangerRed, modifier = Modifier.padding(top = 6.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                    Column(modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                        for (hit in fullSearchHits) {
                            val sid = hit.str("sessionId")
                            val htitle = hit.str("title").ifEmpty { "未命名会话" }
                            val snippet = hit.str("snippet")
                            Column(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    fullSearchOpen = false
                                    onOpenSession(deviceId, sid, htitle)
                                }.padding(vertical = 8.dp),
                            ) {
                                Text(htitle, fontSize = 13.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium, maxLines = 1)
                                Text(snippet, fontSize = 11.5.sp, color = TextMuted, maxLines = 3)
                            }
                            HorizontalDivider(thickness = 0.5.dp, color = BorderLight)
                        }
                        if (!fullSearchBusy && fullSearchQuery.isNotBlank() && fullSearchHits.isEmpty() && fullSearchError.isEmpty()) {
                            Text("没有找到匹配的会话消息", fontSize = 12.sp, color = TextMuted, modifier = Modifier.padding(vertical = 12.dp))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !fullSearchBusy && fullSearchQuery.isNotBlank(), onClick = {
                    val q = fullSearchQuery.trim()
                    fullSearchBusy = true
                    fullSearchError = ""
                    fullSearchHits = emptyList()
                    scope.launch {
                        try {
                            fullSearchHits = controller.searchAcrossSessions(q)
                        } catch (e: Exception) {
                            fullSearchError = e.message ?: "搜索失败，请确认电脑端已升级到支持版本"
                        } finally {
                            fullSearchBusy = false
                        }
                    }
                }) { Text("搜索", color = PrimaryBlue) }
            },
            dismissButton = { TextButton(onClick = { fullSearchOpen = false }) { Text("关闭") } },
        )
    }
}

@Composable
private fun MessageActionMenu(
    expanded: Boolean,
    content: String,
    onDismiss: () -> Unit,
    onQuote: (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text("复制内容", fontSize = 13.sp) },
            onClick = {
                clipboard.setText(AnnotatedString(content))
                Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                onDismiss()
            },
        )
        DropdownMenuItem(
            text = { Text("引用到输入框", fontSize = 13.sp) },
            onClick = {
                onQuote(content)
                onDismiss()
            },
        )
    }
}

@Composable
private fun MessageImages(urls: List<String>, onOpen: (List<String>, Int) -> Unit) {
    val valid = urls.filter { it.isNotEmpty() }
    if (valid.isEmpty()) return
    Column(modifier = Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        valid.forEachIndexed { i, u ->
            RemoteBase64Image(url = u, onClick = { onOpen(valid, i) })
        }
    }
}
