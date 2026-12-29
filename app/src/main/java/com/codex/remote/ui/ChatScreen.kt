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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codex.remote.net.DeviceInfo
import com.codex.remote.net.RemoteBridge
import com.codex.remote.notify.AppVisibility
import com.codex.remote.notify.Notifier
import com.codex.remote.protocol.*
import com.codex.remote.settings.SettingsRepo
import com.codex.remote.ui.components.ImageViewerDialog
import com.codex.remote.ui.components.MarkdownText
import com.codex.remote.ui.components.PromptDialog
import com.codex.remote.ui.components.QuickPromptsSheet
import com.codex.remote.ui.components.RemoteBase64Image
import com.codex.remote.ui.components.SessionMenuSheet
import com.codex.remote.ui.components.SwitchAccountDialog
import com.codex.remote.ui.components.rememberVoiceInput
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
    val createdAt: Long = 0L,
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
    var predictionText by mutableStateOf("")
        private set
    private val settingsRepo = SettingsRepo.get(appContext)
    private val requestedPredictionKeys = HashSet<String>()
    private var predictionUnsupported = false
    private var predictionJob: Job? = null

    fun applyPrediction() {
        val text = predictionText.trim()
        if (text.isNotEmpty()) {
            onInputChange(text)
            predictionText = ""
        }
    }

    private fun clearPrediction() {
        predictionJob?.cancel()
        predictionJob = null
        predictionText = ""
    }

    private fun maybeFetchPrediction() {
        if (closed || predictionUnsupported || !settingsRepo.predictionsEnabled) return
        if (!initialLoaded || !bridge.connected.value || !online || isRunning) return
        if (inputText.isNotEmpty() || pendingImages.isNotEmpty()) return
        val dev = bridge.getDevice(deviceId) ?: return
        if (dev.kind != "cockpit") return
        val lastMsg = messages.lastOrNull() ?: return
        if (lastMsg.isUser) return
        val key = lastMsg.id
        if (key.isEmpty() || requestedPredictionKeys.contains(key) || predictionJob?.isActive == true) return
        requestedPredictionKeys.add(key)
        predictionJob = scope.launch {
            try {
                val res = bridge.rawCommand(
                    deviceId, instanceId(), sessionId,
                    action = "getPrediction", timeoutMs = 20_000,
                ).await()
                if (closed || isRunning || inputText.isNotEmpty()) return@launch
                if (messages.lastOrNull()?.id != key) return@launch
                val suggestion = res.strOrNull("suggestion")?.trim().orEmpty()
                if (suggestion.isNotEmpty()) predictionText = suggestion
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                if (msg.contains("暂未支持") || msg.contains("不支持")) {
                    predictionUnsupported = true
                }
            }
        }
    }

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
        predictionJob?.cancel()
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
                    createdAt = m.long("createdAt") ?: 0L,
                )
            )
        }
        for (opt in optimisticItems) {
            nextList.add(
                ChatMsgUi(
                    id = opt.localId, role = "user", isUser = true, author = "你",
                    content = opt.text, imageIds = emptyList(), imageUrls = emptyList(),
                    pending = opt.localId !in confirmedOptimisticIds,
                    createdAt = System.currentTimeMillis(),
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
        for (i in messages.indices) {
            val m = messages[i]
            if (m.imageIds.isEmpty()) continue
            val urls = m.imageIds.mapNotNull { imageCache[it] }.filter { it.isNotEmpty() }
            if (urls.isNotEmpty() && urls != m.imageUrls) {
                messages[i] = m.copy(imageUrls = urls)
            }
        }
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
            if (nowRunning != wasRunning) {
                bridge.reportSessionRunning(deviceId, sessionId, nowRunning, sessionTitle)
            }
            if (nowRunning) {
                clearPrediction()
            }
            queued = result.arr("queued")?.mapNotNull { it as? JsonObject } ?: emptyList()
            val nextTurnId = result.str("turnId")
            if ((nowRunning || (wasRunning && !nowRunning)) && System.currentTimeMillis() - lastSyncAt > 3500) {
                syncLatest()
            }
            if (currentTurnId.isNotEmpty() && nextTurnId.isNotEmpty() && currentTurnId != nextTurnId) {
                syncLatest()
            }
            currentTurnId = nextTurnId
            if (!nowRunning && initialLoaded) {
                if (wasRunning) {
                    scope.launch {
                        delay(700)
                        maybeFetchPrediction()
                    }
                } else {
                    maybeFetchPrediction()
                }
            }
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
        clearPrediction()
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
                val receipt = call.await()
                val targetSid = receipt.str("sessionId").ifEmpty { sessionId }
                bridge.reportSessionRunning(deviceId, targetSid, true, sessionTitle, fromSend = true)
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
                clearPrediction()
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
                clearPrediction()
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
    val haptic = LocalHapticFeedback.current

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
    var quickSheetOpen by remember { mutableStateOf(false) }
    var moreSheetOpen by remember { mutableStateOf(false) }
    var runningSendMenuOpen by remember { mutableStateOf(false) }
    var messageMenuFor by remember { mutableStateOf<String?>(null) }
    var selectTextContent by remember { mutableStateOf<String?>(null) }
    var runningStartedAt by remember { mutableLongStateOf(0L) }
    var runningElapsedSec by remember { mutableLongStateOf(0L) }
    LaunchedEffect(controller.isRunning) {
        if (controller.isRunning) {
            if (runningStartedAt == 0L) runningStartedAt = System.currentTimeMillis()
            while (true) {
                runningElapsedSec = ((System.currentTimeMillis() - runningStartedAt) / 1000L).coerceAtLeast(0L)
                delay(1000L)
            }
        } else {
            runningStartedAt = 0L
            runningElapsedSec = 0L
        }
    }
    var sessionMenuOpen by remember { mutableStateOf(false) }
    var renameDialog by remember { mutableStateOf(false) }
    var renameInput by remember { mutableStateOf("") }
    var confirmArchive by remember { mutableStateOf(false) }
    var fullSearchOpen by remember { mutableStateOf(false) }
    var fullSearchQuery by remember { mutableStateOf("") }
    var fullSearchHits by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var fullSearchBusy by remember { mutableStateOf(false) }
    var fullSearchError by remember { mutableStateOf("") }
    var outlineOpen by remember { mutableStateOf(false) }
    var confirmStopArmed by remember { mutableStateOf(false) }
    var viewingQueued by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingQuickPrompt by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(confirmStopArmed, controller.isRunning) {
        if (!controller.isRunning) confirmStopArmed = false
        else if (confirmStopArmed) {
            delay(3000L)
            confirmStopArmed = false
        }
    }
    val settings = remember { com.codex.remote.settings.SettingsRepo.get(context) }
    val voiceLang by settings.voiceLangFlow.collectAsStateWithLifecycle()
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        for (u in uris.take(4)) controller.addImage(context, u)
    }
    val launchVoice = rememberVoiceInput(lang = voiceLang) { spoken ->
        val cur = controller.inputText
        val sep = when {
            cur.isBlank() -> ""
            cur.endsWith("\n") || cur.endsWith(" ") -> ""
            else -> " "
        }
        controller.onInputChange(cur + sep + spoken)
    }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchPos by remember { mutableIntStateOf(0) }
    var highlightMsgId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(highlightMsgId) {
        if (highlightMsgId != null) {
            delay(2500L)
            highlightMsgId = null
        }
    }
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
                            Surface(
                                shape = PillShape,
                                color = StatusSlateBg,
                                border = SoftBorder,
                                modifier = Modifier.clip(PillShape).clickable { sessionMenuOpen = true },
                            ) {
                                Text("会话 ▾", color = TextMain, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                            }
                            DropdownMenu(expanded = sessionMenuOpen, onDismissRequest = { sessionMenuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("提问目录", fontSize = 13.sp) },
                                    enabled = controller.messages.any { it.isUser },
                                    onClick = { sessionMenuOpen = false; outlineOpen = true },
                                )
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
                                if (controller.threadUuid() != null) {
                                    DropdownMenuItem(
                                        text = { Text("查看用量", fontSize = 13.sp) },
                                        onClick = { sessionMenuOpen = false; onOpenUsage(controller.threadUuid()!!) },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("复制整段 Markdown", fontSize = 13.sp) },
                                    onClick = { sessionMenuOpen = false; SessionExport.copyMarkdown(context, controller.sessionTitle, controller.messages) },
                                )
                                DropdownMenuItem(
                                    text = { Text("导出会话（含时间）", fontSize = 13.sp) },
                                    onClick = { sessionMenuOpen = false; SessionExport.share(context, controller.sessionTitle, controller.messages) },
                                )
                            }
                        }
                        Spacer(Modifier.width(3.dp))
                        Surface(
                            shape = PillShape,
                            color = if (searchOpen) StatusBlueBg else StatusSlateBg,
                            border = if (searchOpen) BorderStroke(1.dp, StatusBlueBorder) else SoftBorder,
                            modifier = Modifier.clip(PillShape).clickable {
                                searchOpen = !searchOpen
                                if (!searchOpen) highlightMsgId = null
                            },
                        ) {
                            Text("查找", color = if (searchOpen) PrimaryBlue else TextMain, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                        }
                        Spacer(Modifier.width(3.dp))
                        IconButton(onClick = { controller.refreshAll() }) { Icon(Icons.Filled.Refresh, contentDescription = "刷新", tint = PrimaryBlue) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
                AnimatedVisibility(
                    visible = searchOpen,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it; searchPos = 0 },
                            placeholder = { Text("查找消息内容…", fontSize = 12.sp, color = TextMuted) },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = ""; searchPos = 0 }) {
                                        Icon(Icons.Filled.Clear, contentDescription = "清除", tint = TextMuted, modifier = Modifier.size(16.dp))
                                    }
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { goSearch(1) }),
                            modifier = Modifier.weight(1f),
                            shape = PillShape,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PrimaryBlue,
                                unfocusedBorderColor = BorderLight,
                                focusedContainerColor = SurfaceInput,
                                unfocusedContainerColor = SurfaceElevated,
                                cursorColor = PrimaryBlue,
                                focusedTextColor = TextMain,
                                unfocusedTextColor = TextMain,
                            ),
                        )
                        if (searchQuery.isNotBlank()) {
                            StatusPill(
                                "${if (searchHits.isEmpty()) 0 else searchPos + 1}/${searchHits.size}",
                                StatusBlueBg,
                                PrimaryBlue,
                            )
                        }
                        TextButton(onClick = { goSearch(-1) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("↑", fontSize = 14.sp, color = PrimaryBlue, fontWeight = FontWeight.Bold) }
                        TextButton(onClick = { goSearch(1) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("↓", fontSize = 14.sp, color = PrimaryBlue, fontWeight = FontWeight.Bold) }
                        TextButton(onClick = { searchOpen = false; searchQuery = ""; highlightMsgId = null }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("关闭", fontSize = 11.5.sp, color = TextMuted) }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "仅搜已加载的 ${controller.messages.size} 条消息",
                            fontSize = 10.5.sp,
                            color = TextMuted,
                            modifier = Modifier.weight(1f),
                        )
                        if (controller.nextCursor != null) {
                            Text(
                                if (controller.loadingOlder) "加载中…" else "加载更早",
                                fontSize = 10.5.sp,
                                color = PrimaryBlue,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickable(enabled = !controller.loadingOlder) { controller.onLoadOlder() },
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = BorderLight)
            }
        },
        bottomBar = {
            Surface(color = CardWhite, shadowElevation = 8.dp, tonalElevation = 0.dp) {
                Column(
                    modifier = Modifier.fillMaxWidth().imePadding().navigationBarsPadding(),
                ) {
                    HorizontalDivider(thickness = 0.5.dp, color = BorderLight)
                    Column(
                        modifier = Modifier.fillMaxWidth().animateContentSize().padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                    AnimatedVisibility(visible = controller.sendStatus.isNotEmpty()) {
                        val st = controller.sendStatus
                        val isErrorStatus = st.contains("失败") || st.contains("未确认") || st.contains("连接未就绪") || st.contains("超时")
                        val stColor = when {
                            st.contains("已接收") || st.contains("已确认") || st.contains("已插入") || st.contains("已提交") -> SuccessGreen
                            st.contains("失败") || st.contains("未确认") || st.contains("过大") -> DangerRed
                            st.contains("排队") || st.contains("待核对") -> WarnAmber
                            else -> TextMuted
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 3.dp, start = 4.dp, end = 4.dp),
                        ) {
                            Text(
                                st,
                                fontSize = 11.sp,
                                color = stColor,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (isErrorStatus) {
                                Spacer(Modifier.width(6.dp))
                                Surface(
                                    shape = PillShape,
                                    color = StatusBlueBg,
                                    border = BorderStroke(1.dp, StatusBlueBorder),
                                    modifier = Modifier.clip(PillShape).clickable {
                                        if (controller.inputText.isNotBlank() && st.contains("连接未就绪")) {
                                            controller.onSend()
                                        } else {
                                            controller.refreshAll()
                                        }
                                    },
                                ) {
                                    Text(
                                        if (controller.inputText.isNotBlank() && st.contains("连接未就绪")) "重试" else "核对",
                                        fontSize = 10.sp,
                                        color = PrimaryBlue,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                    val effPrompts = controller.effectivePrompts()
                    if (controller.promptNotice.isNotEmpty() && effPrompts.isEmpty()) {
                        Surface(
                            color = StatusOrangeBg,
                            border = BorderStroke(1.dp, StatusOrangeBorder),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                                Text("审批读取提示", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = StatusOrangeText)
                                Spacer(Modifier.height(2.dp))
                                Text(controller.promptNotice, fontSize = 12.sp, color = StatusOrangeSubText, maxLines = 4)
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
                                PulsingDot(color = WarnAmber, size = 8.dp, active = true)
                                Spacer(Modifier.width(8.dp))
                                Text("查看待处理审批/回答（${effPrompts.size}）", fontSize = 13.sp, color = StatusAmberStrongText, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Text("去处理 ›", fontSize = 12.sp, color = StatusAmberText, fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    AnimatedVisibility(visible = controller.isRunning) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
                        ) {
                            PulsingDot(color = WarnAmber, size = 7.dp, active = true)
                            Spacer(Modifier.width(7.dp))
                            Text(
                                "Codex 正在运行 · ${fmtElapsed(runningElapsedSec)}",
                                fontSize = 11.5.sp,
                                color = TextMuted,
                                modifier = Modifier.weight(1f),
                            )
                            Surface(
                                shape = PillShape,
                                color = if (confirmStopArmed) DangerRed else StatusRedBadgeBg,
                                border = BorderStroke(1.dp, if (confirmStopArmed) DangerRed else StatusRedBorder),
                                modifier = Modifier.clip(PillShape).clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    if (confirmStopArmed) {
                                        confirmStopArmed = false
                                        controller.onStopRun()
                                    } else {
                                        confirmStopArmed = true
                                    }
                                },
                            ) {
                                Text(
                                    if (confirmStopArmed) "确认停止?" else "■ 停止",
                                    fontSize = 11.sp,
                                    color = if (confirmStopArmed) Color.White else DangerRed,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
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
                                    shape = PillShape,
                                    color = StatusOrangeBg,
                                    border = BorderStroke(1.dp, StatusOrangeBorder),
                                    modifier = Modifier.clip(PillShape).clickable { viewingQueued = qid to qtext },
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 9.dp, end = 2.dp, top = 1.dp, bottom = 1.dp)) {
                                        Text(qtext, fontSize = 11.5.sp, color = StatusOrangeText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 140.dp))
                                        Text(
                                            "×", fontSize = 14.sp, color = StatusAmberText, fontWeight = FontWeight.Bold,
                                            modifier = Modifier.clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                controller.onRemoveQueued(qid)
                                            }.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (controller.pendingImages.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 4.dp),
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

                    // 输入行只保留：更多(+) / 输入框 / 发送
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        Box {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = StatusSlateBg,
                                border = SoftBorder,
                                modifier = Modifier.size(46.dp).clickable { moreSheetOpen = true },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("+", fontSize = 22.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium)
                                }
                            }
                            if (controller.pendingImages.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 2.dp, y = (-2).dp)
                                        .size(16.dp)
                                        .background(PrimaryBlue, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("${controller.pendingImages.size}", fontSize = 9.5.sp, color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            } else if (controller.access == "full") {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 1.dp, y = (-1).dp)
                                        .size(9.dp)
                                        .background(WarnAmber, CircleShape)
                                        .border(1.5.dp, CardWhite, CircleShape),
                                )
                            }
                        }
                        val predictionsEnabled by remember { SettingsRepo.get(context) }.predictionsFlow.collectAsStateWithLifecycle()
                        val activeSuggestion = if (predictionsEnabled && !controller.isRunning && controller.inputText.isEmpty() && controller.pendingImages.isEmpty()) {
                            controller.predictionText
                        } else ""
                        OutlinedTextField(
                            value = controller.inputText,
                            onValueChange = { controller.onInputChange(it) },
                            placeholder = {
                                if (activeSuggestion.isNotEmpty()) {
                                    Text(
                                        activeSuggestion,
                                        fontSize = 13.5.sp,
                                        color = TextMuted.copy(alpha = 0.78f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                } else {
                                    Text(
                                        if (controller.isRunning) "输入消息，插入或排队…" else "继续对话…",
                                        fontSize = 14.sp,
                                        color = TextMuted,
                                    )
                                }
                            },
                            trailingIcon = if (activeSuggestion.isNotEmpty()) {
                                {
                                    Surface(
                                        shape = PillShape,
                                        color = StatusBlueBg,
                                        border = BorderStroke(1.dp, StatusBlueBorder),
                                        modifier = Modifier
                                            .padding(end = 6.dp)
                                            .clip(PillShape)
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                controller.applyPrediction()
                                            },
                                    ) {
                                        Text(
                                            "✦ 填入",
                                            fontSize = 11.sp,
                                            color = PrimaryBlue,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            } else null,
                            modifier = Modifier.weight(1f).heightIn(min = 46.dp, max = 150.dp),
                            shape = RoundedCornerShape(23.dp),
                            maxLines = 5,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PrimaryBlue,
                                unfocusedBorderColor = BorderLight,
                                focusedContainerColor = SurfaceInput,
                                unfocusedContainerColor = SurfaceInput,
                                cursorColor = PrimaryBlue,
                                focusedTextColor = TextMain,
                                unfocusedTextColor = TextMain,
                            ),
                        )
                        val canSubmit = (controller.inputText.trim().isNotEmpty() || controller.pendingImages.isNotEmpty()) && !controller.sending
                        Box {
                            Box(
                                modifier = Modifier.size(46.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (canSubmit) BrandButtonGradient else Brush.linearGradient(listOf(DisabledSurface, DisabledSurface)))
                                    .clickable(enabled = canSubmit) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (controller.isRunning) runningSendMenuOpen = true else controller.onSend()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Send, contentDescription = "发送", tint = if (canSubmit) Color.White else DisabledContent, modifier = Modifier.size(19.dp))
                            }
                            DropdownMenu(expanded = runningSendMenuOpen, onDismissRequest = { runningSendMenuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("插入当前任务", fontSize = 13.sp) },
                                    onClick = { runningSendMenuOpen = false; controller.onSteer() },
                                )
                                DropdownMenuItem(
                                    text = { Text("加入排队（当前任务结束后发送）", fontSize = 13.sp) },
                                    onClick = { runningSendMenuOpen = false; controller.onQueue() },
                                )
                            }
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
                    ChatLoadingSkeleton()
                }
            }

            if (!controller.loadingInitial && controller.messages.isEmpty() && controller.streamText.isEmpty()) {
                item(key = "empty-chat") {
                    EmptyChatHint(onPick = { controller.onInputChange(it) })
                }
            }

            items(count = controller.messages.size, key = { controller.messages[it].id }) { idx ->
                val m = controller.messages[idx]
                val prevCreatedAt = if (idx > 0) controller.messages[idx - 1].createdAt else 0L
                val showDayDivider = m.createdAt > 0L && (idx == 0 || (prevCreatedAt > 0L && !sameCalendarDay(prevCreatedAt, m.createdAt)))
                val onQuote: (String) -> Unit = { text ->
                    val snippet = text.take(80).replace("\n", " ")
                    val prefix = "引用「$snippet」：\n"
                    controller.onInputChange(prefix + controller.inputText)
                }
                Column(modifier = Modifier.fillMaxWidth()) {
                if (showDayDivider) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = PillShape,
                            color = SurfaceSubtle,
                            border = SoftBorder,
                        ) {
                            Text(
                                fmtDayLabel(m.createdAt),
                                fontSize = 10.5.sp,
                                color = TextMuted,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
                if (m.isUser) {
                    val isLongUser = remember(m.content) { m.content.length > 420 || m.content.count { it == '\n' } >= 10 }
                    var userExpanded by remember(m.id) { mutableStateOf(!isLongUser) }
                    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                        Box(modifier = Modifier.fillMaxWidth(0.9f)) {
                            Surface(
                                color = Color.Transparent,
                                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp),
                                border = if (highlightMsgId == m.id) BorderStroke(2.dp, WarnAmber)
                                    else BorderStroke(1.dp, UserBubbleBorder),
                                modifier = Modifier.fillMaxWidth()
                                    .animateContentSize()
                                    .background(UserBubbleGradient, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp))
                                    .pointerInput(m.id) {
                                        detectTapGestures(onLongPress = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            messageMenuFor = m.id
                                        })
                                    },
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
                                    if (isLongUser && !userExpanded) {
                                        Text(
                                            m.content,
                                            color = BubbleUserText,
                                            fontSize = (13.6f * LocalChatFontScale.current).sp,
                                            lineHeight = (19.5f * LocalChatFontScale.current).sp,
                                            maxLines = 6,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    } else {
                                        MarkdownText(m.content, isUser = true)
                                    }
                                    if (isLongUser) {
                                        Text(
                                            if (userExpanded) "收起 ▲" else "展开全文（${m.content.lines().size} 行）▼",
                                            fontSize = 11.sp,
                                            color = PrimaryBlue,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier
                                                .padding(top = 6.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable { userExpanded = !userExpanded }
                                                .padding(horizontal = 4.dp, vertical = 2.dp),
                                        )
                                    }
                                    MessageImages(m.imageUrls) { urls, i -> viewerUrls = urls; viewerIndex = i }
                                }
                            }
                            MessageActionMenu(
                                expanded = messageMenuFor == m.id,
                                content = m.content,
                                onDismiss = { messageMenuFor = null },
                                onQuote = onQuote,
                                onSelectText = { selectTextContent = it },
                                onRefill = { controller.onInputChange(it) },
                            )
                        }
                        if (m.pending) {
                            Text("发送中…", fontSize = 10.5.sp, color = WarnAmber, modifier = Modifier.padding(end = 4.dp, top = 3.dp))
                        } else if (m.createdAt > 0L) {
                            Text(fmtShortTime(m.createdAt), fontSize = 10.sp, color = TextMuted.copy(alpha = 0.72f), modifier = Modifier.padding(end = 4.dp, top = 2.dp))
                        }
                    }
                } else {
                    val clipboard = LocalClipboardManager.current
                    var copiedMsg by remember(m.id) { mutableStateOf(false) }
                    LaunchedEffect(copiedMsg) {
                        if (copiedMsg) { delay(1500); copiedMsg = false }
                    }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            color = CardWhite,
                            shape = RoundedCornerShape(16.dp),
                            border = if (highlightMsgId == m.id) BorderStroke(2.dp, WarnAmber) else SoftBorder,
                            shadowElevation = 1.dp,
                            modifier = Modifier.fillMaxWidth().pointerInput(m.id) {
                                detectTapGestures(onLongPress = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    messageMenuFor = m.id
                                })
                            },
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier.size(22.dp).clip(RoundedCornerShape(7.dp)).background(HeroGradient),
                                        contentAlignment = Alignment.Center,
                                    ) { Text("C", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Bold) }
                                    Spacer(Modifier.width(8.dp))
                                    Text(m.author, fontSize = 12.sp, color = TextMuted, fontWeight = FontWeight.SemiBold)
                                    if (m.createdAt > 0L) {
                                        Spacer(Modifier.width(6.dp))
                                        Text(fmtShortTime(m.createdAt), fontSize = 10.sp, color = TextMuted.copy(alpha = 0.72f))
                                    }
                                    Spacer(Modifier.weight(1f))
                                    if (m.content.isNotBlank()) {
                                        Surface(
                                            shape = RoundedCornerShape(7.dp),
                                            color = SurfaceSubtle,
                                            modifier = Modifier.clip(RoundedCornerShape(7.dp)).clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onQuote(m.content)
                                            },
                                        ) {
                                            Text(
                                                "引用",
                                                fontSize = 10.sp,
                                                color = TextMuted,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                        Spacer(Modifier.width(5.dp))
                                        Surface(
                                            shape = RoundedCornerShape(7.dp),
                                            color = if (copiedMsg) StatusGreenBg else SurfaceSubtle,
                                            modifier = Modifier.clip(RoundedCornerShape(7.dp)).clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                clipboard.setText(AnnotatedString(m.content))
                                                copiedMsg = true
                                                Toast.makeText(context, "已复制消息", Toast.LENGTH_SHORT).show()
                                            },
                                        ) {
                                            Text(
                                                if (copiedMsg) "已复制 ✓" else "复制",
                                                fontSize = 10.sp,
                                                color = if (copiedMsg) StatusGreenText else TextMuted,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                MarkdownText(m.content, isUser = false)
                                MessageImages(m.imageUrls) { urls, i -> viewerUrls = urls; viewerIndex = i }
                            }
                        }
                        MessageActionMenu(
                            expanded = messageMenuFor == m.id,
                            content = m.content,
                            onDismiss = { messageMenuFor = null },
                            onQuote = onQuote,
                            onSelectText = { selectTextContent = it },
                        )
                    }
                }
                }
            }

            if (controller.streamText.isNotEmpty()) {
                item(key = "stream-live") {
                    Surface(
                        color = CardWhite,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, StreamBorderColor),
                        modifier = Modifier.fillMaxWidth().softCardShadow(2.dp),
                    ) {
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().background(StatusBlueBg).padding(horizontal = 13.dp, vertical = 7.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.8.dp, color = PrimaryBlue)
                                Spacer(Modifier.width(7.dp))
                                Text("Codex 正在输出…", fontSize = 12.sp, color = PrimaryBlue, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                if (controller.isRunning) {
                                    Text(fmtElapsed(runningElapsedSec), fontSize = 10.5.sp, color = TextMuted)
                                }
                            }
                            Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
                                MarkdownText(controller.streamText)
                            }
                        }
                    }
                }
            } else if (controller.isRunning) {
                item(key = "thinking-live") {
                    ThinkingIndicatorCard(elapsedSec = runningElapsedSec)
                }
            }
        }

        AnimatedVisibility(
            visible = !isNearBottom,
            enter = fadeIn() + scaleIn(initialScale = 0.85f),
            exit = fadeOut() + scaleOut(targetScale = 0.85f),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 12.dp),
        ) {
            Surface(
                shape = PillShape,
                color = CardWhite,
                shadowElevation = 6.dp,
                border = BorderStroke(1.dp, BorderLight),
                modifier = Modifier.clickable {
                    scope.launch {
                        val last = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                        try { listState.animateScrollToItem(last) } catch (_: Exception) {}
                    }
                },
            ) {
                Text(
                    if (unreadWhileAway > 0) "↓ 新消息（$unreadWhileAway）" else "↓ 回到底部",
                    fontSize = 12.5.sp,
                    color = PrimaryBlue,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        }
    }

    if (quickSheetOpen) {
        QuickPromptsSheet(
            onPick = { picked ->
                if (controller.inputText.isBlank()) {
                    controller.onInputChange(picked)
                } else {
                    pendingQuickPrompt = picked
                }
            },
            onDismiss = { quickSheetOpen = false },
        )
    }

    pendingQuickPrompt?.let { picked ->
        AlertDialog(
            onDismissRequest = { pendingQuickPrompt = null },
            containerColor = CardWhite,
            title = { Text("插入快捷指令", color = TextMain, fontWeight = FontWeight.Bold) },
            text = { Text("当前输入框已有草稿，要如何插入这条指令？\n\n${picked.take(120)}", color = TextMain, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    val cur = controller.inputText
                    val sep = if (cur.endsWith("\n") || cur.endsWith(" ")) "" else "\n"
                    controller.onInputChange(cur + sep + picked)
                    pendingQuickPrompt = null
                }) { Text("追加到末尾", color = PrimaryBlue, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        controller.onInputChange(picked)
                        pendingQuickPrompt = null
                    }) { Text("替换现有", color = DangerRed) }
                    TextButton(onClick = { pendingQuickPrompt = null }) { Text("取消", color = TextMuted) }
                }
            },
        )
    }

    viewingQueued?.let { (qid, qtext) ->
        val clipboard = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = { viewingQueued = null },
            containerColor = CardWhite,
            title = { Text("排队消息全文", color = TextMain, fontWeight = FontWeight.Bold) },
            text = {
                Box(modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    SelectionContainer { Text(qtext, fontSize = 13.5.sp, color = TextMain, lineHeight = 20.sp) }
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(qtext))
                        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                        viewingQueued = null
                    }) { Text("复制", color = PrimaryBlue) }
                    TextButton(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        controller.onRemoveQueued(qid)
                        viewingQueued = null
                    }) { Text("撤回排队", color = DangerRed, fontWeight = FontWeight.SemiBold) }
                }
            },
            dismissButton = { TextButton(onClick = { viewingQueued = null }) { Text("关闭", color = TextMuted) } },
        )
    }

    if (moreSheetOpen) {
        SessionMenuSheet(
            models = controller.models,
            selectedModelId = controller.selectedModelId,
            modelEnabled = !controller.isRunning,
            onSelectModel = { controller.onModelChange(it) },
            efforts = controller.efforts,
            selectedEffort = controller.selectedEffort,
            onSelectEffort = { controller.onEffortChange(it) },
            access = controller.access,
            onSelectAccess = { mode ->
                if (mode == "full" && controller.access != "full") {
                    moreSheetOpen = false
                    confirmFullAccess = true
                } else {
                    controller.access = mode
                }
            },
            accountVisible = controller.accountBarVisible,
            accountLabel = controller.accountLabel,
            accountNote = controller.accountNote,
            onOpenAccount = {
                if (controller.accountNote == "点击重试" || controller.accountNote == "未走本地号池") controller.refreshAccountBar()
                moreSheetOpen = false
                controller.switchModalVisible = true
            },
            isRunning = controller.isRunning,
            onOpenQuick = { moreSheetOpen = false; quickSheetOpen = true },
            onPickImage = { moreSheetOpen = false; imagePicker.launch("image/*") },
            onVoice = { moreSheetOpen = false; launchVoice() },
            onStop = { moreSheetOpen = false; controller.onStopRun() },
            onExport = {
                moreSheetOpen = false
                SessionExport.share(context, controller.sessionTitle, controller.messages)
            },
            onOpenUsage = controller.threadUuid()?.let { u -> { moreSheetOpen = false; onOpenUsage(u) } },
            onDismiss = { moreSheetOpen = false },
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
            containerColor = CardWhite,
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
            containerColor = CardWhite,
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

    if (outlineOpen) {
        val userEntries = controller.messages.mapIndexedNotNull { idx, msg ->
            if (msg.isUser) idx to msg else null
        }
        AlertDialog(
            onDismissRequest = { outlineOpen = false },
            containerColor = CardWhite,
            title = { Text("提问目录（${userEntries.size}）", color = TextMain, fontWeight = FontWeight.Bold) },
            text = {
                if (userEntries.isEmpty()) {
                    Text("当前暂无提问记录", fontSize = 12.5.sp, color = TextMuted)
                } else {
                    Column(modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                        userEntries.forEachIndexed { qNo, (msgIdx, msg) ->
                            val preview = msg.content.replace(Regex("\\s+"), " ").trim().take(72).ifEmpty { "[附件]" }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        outlineOpen = false
                                        val header = (if (controller.nextCursor != null) 1 else 0) +
                                            (if (controller.loadingInitial && controller.messages.isEmpty()) 1 else 0)
                                        highlightMsgId = msg.id
                                        scope.launch {
                                            try { listState.animateScrollToItem(header + msgIdx) } catch (_: Exception) {}
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 9.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    StatusPill("#${qNo + 1}", StatusBlueBg, PrimaryBlue, fontSize = 10.sp)
                                    Spacer(Modifier.width(6.dp))
                                    if (msg.createdAt > 0L) {
                                        Text(fmtDateTime(msg.createdAt), fontSize = 10.5.sp, color = TextMuted)
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(preview, fontSize = 12.5.sp, color = TextMain, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            HorizontalDivider(thickness = 0.5.dp, color = DividerSoft)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { outlineOpen = false }) { Text("关闭", color = PrimaryBlue) }
            },
        )
    }

    if (fullSearchOpen) {
        AlertDialog(
            onDismissRequest = { if (!fullSearchBusy) fullSearchOpen = false },
            containerColor = CardWhite,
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
    selectTextContent?.let { textToSelect ->
        AlertDialog(
            onDismissRequest = { selectTextContent = null },
            containerColor = CardWhite,
            title = { Text("自由选择文本", color = TextMain, fontWeight = FontWeight.SemiBold) },
            text = {
                Box(modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    SelectionContainer {
                        Text(textToSelect, fontSize = 13.5.sp, color = TextMain, lineHeight = 20.sp)
                    }
                }
            },
            confirmButton = {
                val clipboard = LocalClipboardManager.current
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(textToSelect))
                    Toast.makeText(context, "已复制全部", Toast.LENGTH_SHORT).show()
                    selectTextContent = null
                }) { Text("复制全部", color = PrimaryBlue) }
            },
            dismissButton = {
                TextButton(onClick = { selectTextContent = null }) { Text("关闭", color = TextMuted) }
            },
        )
    }
}

@Composable
private fun ThinkingIndicatorCard(elapsedSec: Long) {
    val transition = rememberInfiniteTransition(label = "thinking-dots")
    val dots = (0..2).map { i ->
        transition.animateFloat(
            initialValue = 0.28f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(600, delayMillis = i * 180),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "dot-$i",
        )
    }
    Surface(
        color = CardWhite,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, StreamBorderColor),
        modifier = Modifier.fillMaxWidth().softCardShadow(1.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Box(
                modifier = Modifier.size(22.dp).clip(RoundedCornerShape(7.dp)).background(HeroGradient),
                contentAlignment = Alignment.Center,
            ) { Text("C", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                dots.forEach { alpha ->
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(PrimaryBlue.copy(alpha = alpha.value), CircleShape),
                    )
                }
            }
            Spacer(Modifier.width(9.dp))
            Text("Codex 正在思考…", fontSize = 12.5.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(fmtElapsed(elapsedSec), fontSize = 11.sp, color = TextMuted)
        }
    }
}

@Composable
private fun EmptyChatHint(onPick: (String) -> Unit) {
    val starters = listOf(
        "总结当前项目结构与核心模块",
        "检查最近改动并运行测试",
        "列出待办事项与潜在风险",
    )
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BrandMark(size = 48.dp, rounded = 15.dp)
        Spacer(Modifier.height(12.dp))
        Text("开始新的对话", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = TextMain)
        Spacer(Modifier.height(4.dp))
        Text("直接输入指令，或点下方常用开场白", fontSize = 12.sp, color = TextMuted)
        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth()) {
            starters.forEach { s ->
                Surface(
                    shape = InnerCardShape,
                    color = CardWhite,
                    border = SoftBorder,
                    modifier = Modifier.fillMaxWidth().clickable { onPick(s) },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                    ) {
                        Text(s, fontSize = 13.sp, color = TextMain, modifier = Modifier.weight(1f))
                        Text("↗", fontSize = 13.sp, color = PrimaryBlue)
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageActionMenu(
    expanded: Boolean,
    content: String,
    onDismiss: () -> Unit,
    onQuote: (String) -> Unit,
    onSelectText: (String) -> Unit,
    onRefill: ((String) -> Unit)? = null,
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
            text = { Text("自由选择文本", fontSize = 13.sp) },
            onClick = {
                onSelectText(content)
                onDismiss()
            },
        )
        if (onRefill != null) {
            DropdownMenuItem(
                text = { Text("重新填入输入框", fontSize = 13.sp) },
                onClick = {
                    onRefill(content)
                    onDismiss()
                },
            )
        }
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
