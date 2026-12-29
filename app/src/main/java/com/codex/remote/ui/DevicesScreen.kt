package com.codex.remote.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codex.remote.net.AuthRepo
import com.codex.remote.net.DeviceInfo
import com.codex.remote.net.RemoteBridge
import com.codex.remote.protocol.arr
import com.codex.remote.protocol.bool
import com.codex.remote.protocol.long
import com.codex.remote.protocol.str
import com.codex.remote.protocol.strOrNull
import com.codex.remote.protocol.threadUuidFromSessionId
import com.codex.remote.settings.SettingsRepo
import com.codex.remote.ui.components.QuickPromptsSheet
import com.codex.remote.ui.components.SwitchAccountDialog
import com.codex.remote.ui.components.rememberVoiceInput
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private data class PendingEntry(
    val sessionId: String,
    val title: String,
    val count: Int,
    val kind: String,
    val singlePromptId: String = "",
    val canAllow: Boolean = false,
    val canDeny: Boolean = false,
)

private enum class SessionFilter { ALL, RUNNING, PENDING, STARRED }

private val HOME_STARTERS = listOf(
    "查看当前项目状态与最近改动",
    "运行测试并定位修复失败项",
    "先制定实现计划，暂不修改文件",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(
    auth: AuthRepo,
    bridge: RemoteBridge,
    onOpenProject: (deviceId: String, projectId: String, projectName: String) -> Unit,
    onOpenSession: (deviceId: String, sessionId: String, title: String) -> Unit,
    onOpenUsage: (deviceId: String, threadId: String, title: String) -> Unit,
    onLogout: () -> Unit,
    onCheckUpdate: () -> Unit = {},
    onEnableNotifications: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { SettingsRepo.get(context) }
    val devices by bridge.devices.collectAsStateWithLifecycle()
    val connected by bridge.connected.collectAsStateWithLifecycle()
    val reconnecting by bridge.reconnecting.collectAsStateWithLifecycle()
    val syncing by bridge.syncing.collectAsStateWithLifecycle()
    val pendingMap by bridge.pendingPrompts.collectAsStateWithLifecycle()
    val prefs = remember { context.getSharedPreferences("codex_remote_prefs", Context.MODE_PRIVATE) }
    var username by remember { mutableStateOf("") }
    var quickSwitch by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var selectedId by remember { mutableStateOf(prefs.getString("selected_device_id", "").orEmpty()) }
    var refreshing by remember { mutableStateOf(false) }
    var filterName by rememberSaveable { mutableStateOf(SessionFilter.ALL.name) }
    val filter = remember(filterName) { runCatching { SessionFilter.valueOf(filterName) }.getOrDefault(SessionFilter.ALL) }
    val setFilter: (SessionFilter) -> Unit = { filterName = it.name }
    var keyword by rememberSaveable { mutableStateOf("") }
    var activeTab by rememberSaveable(selectedId) { mutableIntStateOf(0) }
    var stars by remember { mutableStateOf(emptyMap<String, String>()) }
    var draftIds by remember { mutableStateOf(emptySet<String>()) }
    var renameTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var archiveTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var newQuickOpen by remember { mutableStateOf(false) }
    var decidingPromptId by remember { mutableStateOf<String?>(null) }
    val voiceLang by settings.voiceLangFlow.collectAsStateWithLifecycle()
    val launchNewVoice = rememberVoiceInput(lang = voiceLang) { spoken ->
        val sep = if (newText.isBlank() || newText.endsWith(" ") || newText.endsWith("\n")) "" else " "
        newText += sep + spoken
    }
    var notifEnabled by remember {
        mutableStateOf(
            com.codex.remote.notify.Notifier.checkHealth(context).let {
                it.appEnabled && it.taskDoneEnabled && it.approvalEnabled
            },
        )
    }

    var newDialogOpen by remember { mutableStateOf(false) }
    var newProjectId by remember { mutableStateOf("") }
    var newText by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var createError by remember { mutableStateOf("") }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val h = com.codex.remote.notify.Notifier.checkHealth(context)
                notifEnabled = h.appEnabled && h.taskDoneEnabled && h.approvalEnabled
                if (selectedId.isNotEmpty()) draftIds = SettingsRepo.getDraftSessionIds(context, selectedId)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(selectedId) {
        draftIds = if (selectedId.isNotEmpty()) SettingsRepo.getDraftSessionIds(context, selectedId) else emptySet()
    }

    val selected = devices.firstOrNull { it.id == selectedId }
        ?: devices.firstOrNull { it.online }
        ?: devices.firstOrNull()

    val pendingItems = remember(selected, pendingMap) {
        val dev = selected
        if (dev == null) emptyList<PendingEntry>()
        else {
            val titles = HashMap<String, String>()
            for (s in dev.recent) {
                val sid = s.str("id")
                if (sid.isNotEmpty()) titles[sid] = s.str("title").ifEmpty { "未命名会话" }
            }
            for (p in dev.projects) {
                for (sEl in p.arr("sessions") ?: emptyList()) {
                    val s = sEl as? JsonObject ?: continue
                    val sid = s.str("id")
                    if (sid.isNotEmpty() && !titles.containsKey(sid)) {
                        titles[sid] = s.str("title").ifEmpty { "未命名会话" }
                    }
                }
            }
            val prefix = dev.id + "|"
            pendingMap.entries
                .filter { it.key.startsWith(prefix) && it.value.isNotEmpty() }
                .map { (key, ps) ->
                    val sid = key.substringAfter(prefix)
                    val first = ps.firstOrNull()
                    val kind = first?.str("kind").orEmpty()
                    val canQuick = ps.size == 1 && kind != "questions" && first != null &&
                        (first.bool("allow") == true || first.bool("deny") == true)
                    PendingEntry(
                        sessionId = sid,
                        title = titles[sid] ?: "未命名会话",
                        count = ps.size,
                        kind = kind,
                        singlePromptId = if (canQuick) first?.str("id").orEmpty() else "",
                        canAllow = canQuick && first?.bool("allow") == true,
                        canDeny = canQuick && first?.bool("deny") == true,
                    )
                }
                .sortedByDescending { it.count }
        }
    }
    val pendingByDevice = remember(pendingMap) {
        val counts = HashMap<String, Int>()
        for (e in pendingMap) {
            if (e.value.isEmpty()) continue
            val did = e.key.substringBefore("|")
            counts[did] = (counts[did] ?: 0) + e.value.size
        }
        counts
    }

    LaunchedEffect(selected?.id) {
        val id = selected?.id ?: return@LaunchedEffect
        if (id != selectedId) {
            selectedId = id
            prefs.edit().putString("selected_device_id", id).apply()
        }
    }

    LaunchedEffect(Unit) {
        bridge.restoreInstanceSelection(settings.getAllInstances())
        bridge.start()
        bridge.refresh()
        username = auth.me()?.strOrNull("username") ?: ""
    }

    LaunchedEffect(selected?.id) {
        val did = selected?.id
        stars = if (did != null) settings.getStars(did) else emptyMap()
        if (did != null && newProjectId.isEmpty()) {
            val savedPid = prefs.getString("last_new_project_$did", "").orEmpty()
            val exists = selected?.projects?.any { it.str("id") == savedPid } == true
            newProjectId = if (exists) savedPid else selected?.projects?.firstOrNull()?.str("id").orEmpty()
        }
    }

    fun selectDevice(id: String) {
        selectedId = id
        newProjectId = ""
        prefs.edit().putString("selected_device_id", id).apply()
    }

    Scaffold(
        topBar = {
            Column(modifier = Modifier.background(HeaderSoftGradient)) {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BrandMark(size = 34.dp, rounded = 11.dp)
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("Codex Remote", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextMain)
                                Text(
                                    if (username.isNotEmpty()) username else "远程会话控制台",
                                    fontSize = 11.sp,
                                    color = TextMuted,
                                )
                            }
                        }
                    },
                    actions = {
                        Surface(
                            shape = PillShape,
                            color = StatusBlueBg,
                            border = BorderStroke(1.dp, StatusBlueBorder),
                            modifier = Modifier.clickable { onCheckUpdate() },
                        ) {
                            Text(
                                "检查更新",
                                fontSize = 11.5.sp,
                                color = PrimaryBlue,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                        Spacer(Modifier.width(2.dp))
                        IconButton(onClick = { bridge.refresh() }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "刷新", tint = PrimaryBlue)
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Filled.Settings, contentDescription = "设置", tint = PrimaryBlue)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
                HorizontalDivider(thickness = 1.dp, color = BorderLight)
            }
        },
        floatingActionButton = {
            val cur = selected
            AnimatedVisibility(
                visible = cur != null && cur.online && cur.projects.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Box(
                    modifier = Modifier
                        .shadow(8.dp, PillShape, ambientColor = Color(0x403B4FD8), spotColor = Color(0x403B4FD8))
                        .clip(PillShape)
                        .background(BrandButtonGradient)
                        .clickable {
                            newProjectId = cur?.projects?.firstOrNull()?.str("id").orEmpty()
                            createError = ""
                            newDialogOpen = true
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("新会话", fontSize = 13.5.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        },
        containerColor = BgLight,
    ) { inner ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                bridge.refresh()
                scope.launch { delay(900); refreshing = false }
            },
            modifier = Modifier.fillMaxSize().padding(inner),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 84.dp),
            ) {
                if (!notifEnabled) {
                    item(key = "notif-banner") {
                        NotificationBanner(onEnable = onEnableNotifications)
                    }
                }

                item(key = "channel-status") {
                    val label = when {
                        connected && syncing -> "加密通道已连接 · 同步最新会话中…"
                        connected -> "加密通道已连接"
                        reconnecting && devices.isNotEmpty() -> "正在重连…（当前展示本地缓存）"
                        reconnecting -> "连接中断，正在自动重连…"
                        devices.isNotEmpty() -> "正在连接…（先展示本地缓存）"
                        else -> "正在连接远程控制通道…"
                    }
                    val color = if (connected) SuccessGreen else WarnAmber
                    val chipBg = if (connected) StatusGreenBg else StatusAmberBg
                    Surface(
                        shape = PillShape,
                        color = chipBg,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            PulsingDot(color = color, size = 8.dp, active = connected || reconnecting)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                label,
                                fontSize = 12.sp,
                                color = if (connected) StatusGreenText else StatusAmberText,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                if (devices.isEmpty()) "无已绑定电脑" else "已绑定 ${devices.size} 台",
                                fontSize = 11.5.sp,
                                color = TextMuted,
                            )
                        }
                    }
                }

                if (pendingItems.isNotEmpty()) {
                    val pendingDevice = selected
                    item(key = "pending-hub") {
                        PendingHubCard(
                            items = pendingItems,
                            decidingPromptId = decidingPromptId,
                            onOpen = { sid, title ->
                                if (pendingDevice != null) onOpenSession(pendingDevice.id, sid, title)
                            },
                            onQuickDecision = { entry, decision ->
                                val dev = pendingDevice ?: return@PendingHubCard
                                val pid = entry.singlePromptId
                                if (pid.isEmpty() || decidingPromptId != null) return@PendingHubCard
                                decidingPromptId = pid
                                scope.launch {
                                    try {
                                        bridge.rawCommand(
                                            deviceId = dev.id,
                                            instanceId = dev.instanceId,
                                            sessionId = entry.sessionId,
                                            action = "replyPrompt",
                                            fields = buildJsonObject {
                                                put("promptId", pid)
                                                put("decision", decision)
                                            },
                                            timeoutMs = 20_000,
                                        ).await()
                                        com.codex.remote.notify.Notifier.clearApprovalNotification(context, dev.id, entry.sessionId, pid)
                                        val rest = bridge.pendingPrompts.value[RemoteBridge.promptKey(dev.id, entry.sessionId)]
                                            .orEmpty().filter { it.str("id") != pid }
                                        bridge.setSessionPrompts(dev.id, entry.sessionId, rest)
                                        Toast.makeText(context, if (decision == "accept") "已允许" else "已拒绝", Toast.LENGTH_SHORT).show()
                                    } catch (e: Exception) {
                                        Toast.makeText(context, e.message ?: "操作失败，请进入会话处理", Toast.LENGTH_SHORT).show()
                                    } finally {
                                        decidingPromptId = null
                                    }
                                }
                            },
                        )
                    }
                }

                val cur = selected
                if (cur != null) {
                    val runningTotal = cur.recent.count { it.bool("running") == true }
                    val pendingTotal = pendingByDevice[cur.id] ?: 0
                    item(key = "device-switcher") {
                        DeviceSwitcherCard(
                            devices = devices,
                            selected = cur,
                            pendingByDevice = pendingByDevice,
                            runningTotal = runningTotal,
                            pendingTotal = pendingTotal,
                            onSelect = { selectDevice(it) },
                            onOpenUsage = { onOpenUsage(cur.id, "", "服务用量") },
                            onSelectInstance = { iid ->
                                bridge.selectInstance(cur.id, iid)
                                settings.setInstance(cur.id, iid)
                            },
                            onTapRunning = { activeTab = 0; setFilter(SessionFilter.RUNNING) },
                            onTapPending = { activeTab = 0; setFilter(SessionFilter.PENDING) },
                            onTapProjects = { activeTab = 1 },
                            onTapSessions = { activeTab = 0; setFilter(SessionFilter.ALL) },
                        )
                    }
                    item(key = "device-content-${cur.id}-${cur.instanceId}") {
                        DeviceContentCard(
                            device = cur,
                            pendingMap = pendingMap,
                            stars = stars,
                            draftIds = draftIds,
                            tab = activeTab,
                            onTabChange = { activeTab = it },
                            filter = filter,
                            keyword = keyword,
                            onKeywordChange = { keyword = it },
                            onFilterChange = setFilter,
                            onToggleStar = { sid, title ->
                                stars = settings.setStar(cur.id, sid, if (stars.containsKey(sid)) "" else title)
                            },
                            onOpenProject = { pid, pname -> onOpenProject(cur.id, pid, pname) },
                            onOpenSession = { sid, title -> onOpenSession(cur.id, sid, title) },
                            onQuickSwitch = { threadId, title -> quickSwitch = Triple(cur.id, threadId, title) },
                            onOpenUsage = { tid, title -> onOpenUsage(cur.id, tid, title) },
                            onRequestRename = { sid, title -> renameInput = title; renameTarget = sid to title },
                            onRequestArchive = { sid, title -> archiveTarget = sid to title },
                        )
                    }
                } else if (!connected) {
                    item(key = "skeleton") {
                        SessionListSkeleton(count = 4)
                    }
                } else if (connected) {
                    item(key = "empty") {
                        Surface(
                            shape = CardShape,
                            color = CardWhite,
                            border = SoftBorder,
                            modifier = Modifier.fillMaxWidth().softCardShadow(2.dp),
                        ) {
                            EmptyStateView(
                                glyph = "›_",
                                title = "还没有绑定电脑",
                                subtitle = "请在电脑端远程控制中复制固定码，前往设置绑定到当前账号。",
                                actionLabel = "前往设置绑定",
                                onAction = onOpenSettings,
                            )
                        }
                    }
                }

                item(key = "footer") {
                    val ver = remember {
                        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
                    }
                    if (ver.isNotEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Codex Remote v$ver · 端到端加密", fontSize = 11.sp, color = TextMuted)
                        }
                    }
                }
            }
        }
    }

    if (newDialogOpen && selected != null) {
        val dev = selected
        val projects = dev.projects
        val activeProj = projects.firstOrNull { it.str("id") == newProjectId } ?: projects.firstOrNull()
        AlertDialog(
            onDismissRequest = { if (!creating) newDialogOpen = false },
            containerColor = CardWhite,
            title = { Text("发起新会话", color = TextMain, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("选择项目", fontSize = 11.5.sp, color = TextMuted, fontWeight = FontWeight.Medium)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (p in projects) {
                            val pid = p.str("id")
                            val pname = p.str("name").ifEmpty { "未分组" }
                            val isSel = activeProj?.str("id") == pid
                            Surface(
                                shape = PillShape,
                                color = if (isSel) PrimaryFill else SurfaceSubtle,
                                modifier = Modifier.clickable(enabled = !creating) { newProjectId = pid },
                            ) {
                                Text(
                                    pname,
                                    fontSize = 11.5.sp,
                                    color = if (isSel) Color.White else TextMain,
                                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = newText,
                        onValueChange = { newText = it },
                        placeholder = { Text("输入第一条指令，发送后立即开始…", fontSize = 13.sp, color = TextMuted) },
                        enabled = !creating,
                        minLines = 3,
                        maxLines = 6,
                        shape = InnerCardShape,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            shape = PillShape,
                            color = SurfaceSubtle,
                            border = SoftBorder,
                            modifier = Modifier.clickable(enabled = !creating) { newQuickOpen = true },
                        ) {
                            Text("⌘ 快捷指令", fontSize = 10.5.sp, color = TextMain, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                        }
                        Surface(
                            shape = PillShape,
                            color = StatusAmberBg,
                            border = BorderStroke(1.dp, StatusAmberBorder),
                            modifier = Modifier.clickable(enabled = !creating) { launchNewVoice() },
                        ) {
                            Text("◎ 语音", fontSize = 10.5.sp, color = StatusAmberText, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                        }
                        for (s in HOME_STARTERS) {
                            Surface(
                                shape = PillShape,
                                color = StatusBlueBg,
                                border = BorderStroke(1.dp, StatusBlueBorder),
                                modifier = Modifier.clickable(enabled = !creating) { newText = s },
                            ) {
                                Text(
                                    s,
                                    fontSize = 10.5.sp,
                                    color = PrimaryBlue,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                    if (createError.isNotEmpty()) {
                        Text(createError, fontSize = 12.sp, color = DangerRed)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !creating && newText.isNotBlank() && activeProj != null,
                    onClick = {
                        val text = newText.trim()
                        val pid = activeProj?.str("id").orEmpty()
                        if (text.isEmpty() || pid.isEmpty() || creating) return@TextButton
                        prefs.edit().putString("last_new_project_${dev.id}", pid).apply()
                        creating = true
                        createError = ""
                        scope.launch {
                            try {
                                val res = bridge.rawCommand(
                                    deviceId = dev.id,
                                    projectId = pid,
                                    action = "createSession",
                                    fields = buildJsonObject { put("text", text) },
                                    timeoutMs = 25_000,
                                ).await()
                                creating = false
                                val sid = res.strOrNull("sessionId")
                                if (!sid.isNullOrEmpty()) {
                                    newDialogOpen = false
                                    newText = ""
                                    bridge.refresh()
                                    onOpenSession(dev.id, sid, text.take(24))
                                } else {
                                    createError = "未返回会话编号，请刷新列表核对是否已创建"
                                }
                            } catch (e: Exception) {
                                creating = false
                                createError = (e.message ?: "创建失败") + "（请刷新核对避免重复提交）"
                            }
                        }
                    },
                ) { Text(if (creating) "创建中…" else "创建并开始", color = PrimaryBlue, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(enabled = !creating, onClick = { newDialogOpen = false }) { Text("取消", color = TextMuted) }
            },
        )
    }

    if (newQuickOpen) {
        QuickPromptsSheet(
            onPick = { picked ->
                val sep = if (newText.isBlank() || newText.endsWith("\n") || newText.endsWith(" ")) "" else "\n"
                newText += sep + picked
            },
            onDismiss = { newQuickOpen = false },
        )
    }

    quickSwitch?.let { qs ->
        SwitchAccountDialog(
            bridge = bridge, deviceId = qs.first, threadId = qs.second, sessionTitle = qs.third,
            onDismiss = { quickSwitch = null },
        )
    }

    renameTarget?.let { (sid, _) ->
        val dev = selected
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = CardWhite,
            title = { Text("重命名会话", color = TextMain, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it.take(160) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    placeholder = { Text("输入新标题", fontSize = 12.sp, color = TextMuted) },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(enabled = renameInput.isNotBlank() && dev != null, onClick = {
                    val targetDev = dev ?: return@TextButton
                    val nextTitle = renameInput.trim()
                    renameTarget = null
                    scope.launch {
                        try {
                            bridge.rawCommand(
                                targetDev.id, targetDev.instanceId, sid, action = "renameThread",
                                fields = kotlinx.serialization.json.buildJsonObject {
                                    put("text", kotlinx.serialization.json.JsonPrimitive(nextTitle))
                                },
                                timeoutMs = 20_000,
                            ).await()
                            Toast.makeText(context, "已重命名", Toast.LENGTH_SHORT).show()
                            bridge.refresh()
                        } catch (e: Exception) {
                            Toast.makeText(context, e.message ?: "重命名失败", Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text("保存", color = PrimaryBlue, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("取消", color = TextMuted) } },
        )
    }

    archiveTarget?.let { (sid, title) ->
        val dev = selected
        AlertDialog(
            onDismissRequest = { archiveTarget = null },
            containerColor = CardWhite,
            title = { Text("归档会话", color = TextMain, fontWeight = FontWeight.Bold) },
            text = { Text("确认将「$title」归档？归档后不会再出现在默认会话列表中。", color = TextMain, fontSize = 13.5.sp) },
            confirmButton = {
                TextButton(enabled = dev != null, onClick = {
                    val targetDev = dev ?: return@TextButton
                    archiveTarget = null
                    scope.launch {
                        try {
                            bridge.rawCommand(
                                targetDev.id, targetDev.instanceId, sid, action = "archiveThread",
                                timeoutMs = 20_000,
                            ).await()
                            Toast.makeText(context, "已归档", Toast.LENGTH_SHORT).show()
                            bridge.refresh()
                        } catch (e: Exception) {
                            Toast.makeText(context, e.message ?: "归档失败", Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text("归档", color = DangerRed, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { archiveTarget = null }) { Text("取消", color = TextMuted) } },
        )
    }
}

@Composable
private fun NotificationBanner(onEnable: () -> Unit) {
    Surface(
        color = StatusOrangeBg,
        shape = InnerCardShape,
        border = BorderStroke(1.dp, StatusOrangeBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(30.dp).background(StatusOrangeIconBg, CircleShape), contentAlignment = Alignment.Center) {
                Text("!", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = StatusOrangeAccent)
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("通知提醒未开启", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = StatusOrangeText)
                Spacer(Modifier.height(2.dp))
                Text("开启后，任务完成和需要审批时会弹窗提醒", fontSize = 11.5.sp, color = StatusOrangeSubText)
            }
            Surface(
                shape = PillShape,
                color = CardWhite,
                border = BorderStroke(1.dp, StatusOrangeBorder),
                modifier = Modifier.clickable { onEnable() },
            ) {
                Text(
                    "去开启",
                    fontSize = 12.sp,
                    color = StatusOrangeAccent,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun PendingHubCard(
    items: List<PendingEntry>,
    decidingPromptId: String? = null,
    onOpen: (sessionId: String, title: String) -> Unit,
    onQuickDecision: (PendingEntry, String) -> Unit = { _, _ -> },
) {
    val total = items.sumOf { it.count }
    val shown = items.take(6)
    Surface(
        shape = CardShape,
        color = StatusAmberBg,
        border = BorderStroke(1.dp, StatusAmberBorder),
        modifier = Modifier.fillMaxWidth().softCardShadow(2.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(28.dp).background(StatusAmberBadgeBg, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Text("!", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = StatusAmberText) }
                Spacer(Modifier.width(9.dp))
                Text("待你处理（$total）", fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = StatusAmberStrongText)
                Spacer(Modifier.weight(1f))
                StatusPill("点击直达", StatusAmberBadgeBg, StatusAmberText, fontSize = 10.5.sp)
            }
            Spacer(Modifier.height(7.dp))
            shown.forEachIndexed { i, entry ->
                val busy = decidingPromptId != null && decidingPromptId == entry.singlePromptId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onOpen(entry.sessionId, entry.title) }
                        .background(StatusAmberRowBg)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            entry.title,
                            fontSize = 13.sp,
                            color = TextMain,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    if (entry.canDeny || entry.canAllow) {
                        if (entry.canDeny) {
                            Surface(
                                shape = PillShape,
                                color = StatusRedBg,
                                border = BorderStroke(1.dp, StatusRedBorder),
                                modifier = Modifier.clip(PillShape).clickable(enabled = !busy) { onQuickDecision(entry, "decline") },
                            ) {
                                Text("拒绝", fontSize = 10.5.sp, color = DangerRed, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        if (entry.canAllow) {
                            Surface(
                                shape = PillShape,
                                color = PrimaryFill,
                                modifier = Modifier.clip(PillShape).clickable(enabled = !busy) { onQuickDecision(entry, "accept") },
                            ) {
                                Text(if (busy) "…" else "允许", fontSize = 10.5.sp, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                        }
                    } else {
                        StatusPill(
                            "${if (entry.kind == "questions") "待回答" else "待审批"} ${entry.count}",
                            StatusAmberBadgeBg,
                            StatusAmberText,
                        )
                    }
                }
                if (i < shown.lastIndex) Spacer(Modifier.height(5.dp))
            }
            if (items.size > shown.size) {
                Text(
                    "另有 ${items.size - shown.size} 个会话待处理",
                    fontSize = 11.sp,
                    color = StatusAmberText,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun DeviceSwitcherCard(
    devices: List<DeviceInfo>,
    selected: DeviceInfo,
    pendingByDevice: Map<String, Int>,
    runningTotal: Int,
    pendingTotal: Int,
    onSelect: (String) -> Unit,
    onOpenUsage: () -> Unit,
    onSelectInstance: (String) -> Unit,
    onTapRunning: () -> Unit = {},
    onTapPending: () -> Unit = {},
    onTapProjects: () -> Unit = {},
    onTapSessions: () -> Unit = {},
) {
    Surface(
        shape = CardShape,
        color = CardWhite,
        border = SoftBorder,
        modifier = Modifier.fillMaxWidth().softCardShadow(3.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (selected.online) HeroGradient else OfflineHeroGradient)
                    .padding(horizontal = 15.dp, vertical = 14.dp),
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("›_", fontSize = 20.sp, color = Color(0xFF93C5FD), fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                selected.name,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(5.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                PulsingDot(
                                    color = if (selected.online) Color(0xFF6EE7B7) else Color(0xFFCBD5E1),
                                    size = 7.dp,
                                    active = selected.online,
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (selected.online) "在线" else "离线",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color.White.copy(alpha = 0.92f),
                                )
                                Spacer(Modifier.width(7.dp))
                                Surface(shape = RoundedCornerShape(6.dp), color = Color.White.copy(alpha = 0.18f)) {
                                    Text(
                                        if (selected.kind == "cockpit") "Cockpit" else "Agent",
                                        fontSize = 10.sp,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }
                        if (selected.online && selected.accountBridge) {
                            Surface(
                                shape = PillShape,
                                color = Color.White.copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                                modifier = Modifier.clickable { onOpenUsage() },
                            ) {
                                Text(
                                    "用量 ›",
                                    fontSize = 12.sp,
                                    color = Color.White,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }

                    if (selected.online) {
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HeroStatTile("运行中", "$runningTotal", if (runningTotal > 0) Color(0xFF6EE7B7) else Color.White, Modifier.weight(1f), onClick = onTapRunning)
                            HeroStatTile("待处理", "$pendingTotal", if (pendingTotal > 0) Color(0xFFFDE68A) else Color.White, Modifier.weight(1f), onClick = onTapPending)
                            HeroStatTile("项目", "${selected.projects.size}", Color.White, Modifier.weight(1f), onClick = onTapProjects)
                            HeroStatTile("会话", "${selected.recent.size}", Color.White, Modifier.weight(1f), onClick = onTapSessions)
                        }
                    }
                }
            }

            if (devices.size > 1) {
                Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("切换电脑", fontSize = 11.5.sp, color = TextMuted, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.width(8.dp))
                        Row(
                            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (d in devices) {
                                val sel = d.id == selected.id
                                Surface(
                                    shape = PillShape,
                                    color = if (sel) PrimaryFill else SurfaceSubtle,
                                    border = if (sel) null else BorderStroke(1.dp, BorderLight),
                                    modifier = Modifier.clickable { onSelect(d.id) },
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    ) {
                                        Box(
                                            Modifier.size(6.dp).background(
                                                if (d.online) (if (sel) Color.White else SuccessGreen) else DisabledContent,
                                                CircleShape,
                                            ),
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            d.name,
                                            fontSize = 12.sp,
                                            color = if (sel) Color.White else TextMain,
                                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 130.dp),
                                        )
                                        val badge = pendingByDevice[d.id] ?: 0
                                        if (badge > 0) {
                                            Spacer(Modifier.width(5.dp))
                                            Surface(shape = PillShape, color = StatusAmberBadgeBg) {
                                                Text(
                                                    "$badge",
                                                    fontSize = 10.sp,
                                                    color = StatusAmberText,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 5.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (selected.instances.size > 1) {
                if (devices.size > 1) HorizontalDivider(thickness = 0.5.dp, color = DividerSoft)
                Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("窗口", fontSize = 11.5.sp, color = TextMuted, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.width(8.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for ((idx, inst) in selected.instances.withIndex()) {
                                val sel = inst.id == selected.instanceId
                                Surface(
                                    shape = PillShape,
                                    color = if (sel) StatusBlueBg else StatusSlateBg,
                                    border = if (sel) BorderStroke(1.dp, StatusBlueBorder) else null,
                                    modifier = Modifier.clickable { onSelectInstance(inst.id) },
                                ) {
                                    Text(
                                        "窗口 ${idx + 1}${if (inst.online) "" else " · 离线"}",
                                        fontSize = 11.5.sp,
                                        color = if (sel) PrimaryBlue else TextMuted,
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroStatTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .background(Color.White.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = valueColor)
        Text(label, fontSize = 10.sp, color = Color.White.copy(alpha = 0.78f))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeviceContentCard(
    device: DeviceInfo,
    pendingMap: Map<String, List<JsonObject>>,
    stars: Map<String, String>,
    draftIds: Set<String>,
    tab: Int,
    onTabChange: (Int) -> Unit,
    filter: SessionFilter,
    keyword: String,
    onKeywordChange: (String) -> Unit,
    onFilterChange: (SessionFilter) -> Unit,
    onToggleStar: (String, String) -> Unit,
    onOpenProject: (String, String) -> Unit,
    onOpenSession: (String, String) -> Unit,
    onQuickSwitch: (threadId: String, title: String) -> Unit,
    onOpenUsage: (threadId: String, title: String) -> Unit,
    onRequestRename: (sessionId: String, title: String) -> Unit,
    onRequestArchive: (sessionId: String, title: String) -> Unit,
) {
    var menuForSid by remember(device.id) { mutableStateOf<String?>(null) }
    var showAllSessions by rememberSaveable(device.id, filter.name, keyword) { mutableStateOf(false) }
    val sessionProjectNames = remember(device.projects) {
        val map = HashMap<String, String>()
        for (pEl in device.projects) {
            val p = pEl as? JsonObject ?: continue
            val pname = p.str("name")
            for (sEl in p.arr("sessions") ?: emptyList()) {
                val s = sEl as? JsonObject ?: continue
                val sid = s.str("id")
                if (sid.isNotEmpty() && !map.containsKey(sid)) map[sid] = pname
            }
        }
        map
    }

    Surface(
        shape = CardShape,
        color = CardWhite,
        border = SoftBorder,
        modifier = Modifier.fillMaxWidth().softCardShadow(2.dp).animateContentSize(),
    ) {
        val focusManager = LocalFocusManager.current
        val haptic = LocalHapticFeedback.current
        Column(modifier = Modifier.padding(13.dp)) {
            if (!device.online) {
                EmptyStateView(
                    glyph = "○",
                    title = "电脑当前离线",
                    subtitle = "连接恢复后即可查看项目、会话与待审批内容。",
                )
                return@Column
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceSubtle, RoundedCornerShape(12.dp))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val tabs = listOf("最近会话（${device.recent.size}）", "项目（${device.projects.size}）")
                for ((i, title) in tabs.withIndex()) {
                    val sel = tab == i
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (sel) Modifier.shadow(2.dp, RoundedCornerShape(10.dp), ambientColor = SoftShadowColor, spotColor = SoftSpotColor)
                                else Modifier,
                            )
                            .background(if (sel) CardWhite else Color.Transparent, RoundedCornerShape(10.dp))
                            .clickable { onTabChange(i) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            title,
                            fontSize = 12.sp,
                            color = if (sel) PrimaryBlue else TextMuted,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }

            Spacer(Modifier.height(9.dp))

            // 快捷搜索框
            OutlinedTextField(
                value = keyword,
                onValueChange = onKeywordChange,
                placeholder = {
                    Text(
                        if (tab == 0) "筛选会话标题或项目名…" else "筛选项目名称…",
                        fontSize = 12.5.sp,
                        color = TextMuted,
                    )
                },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = TextMuted, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (keyword.isNotEmpty()) {
                        IconButton(onClick = { onKeywordChange("") }) {
                            Icon(Icons.Filled.Clear, contentDescription = "清除", tint = TextMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                shape = PillShape,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = PrimaryBlue,
                    unfocusedBorderColor = BorderLight,
                    focusedContainerColor = SurfaceInput,
                    unfocusedContainerColor = SurfaceElevated,
                    cursorColor = PrimaryBlue,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
            )

            if (tab == 0) {
                val q = keyword.trim()
                val runningCount = remember(device.recent) { device.recent.count { it.bool("running") == true } }
                val pendingCountAll = remember(device.recent, pendingMap) {
                    device.recent.count { pendingMap[RemoteBridge.promptKey(device.id, it.str("id"))].orEmpty().isNotEmpty() }
                }
                val starredCount = remember(device.recent, stars) {
                    device.recent.count { stars.containsKey(it.str("id")) }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChipPill("全部 ${device.recent.size}", filter == SessionFilter.ALL) { onFilterChange(SessionFilter.ALL) }
                    FilterChipPill("进行中 $runningCount", filter == SessionFilter.RUNNING, activeBg = StatusGreenBg, activeFg = StatusGreenText) {
                        onFilterChange(SessionFilter.RUNNING)
                    }
                    FilterChipPill("待处理 $pendingCountAll", filter == SessionFilter.PENDING, activeBg = StatusAmberBg, activeFg = StatusAmberText) {
                        onFilterChange(SessionFilter.PENDING)
                    }
                    FilterChipPill("★ 收藏 $starredCount", filter == SessionFilter.STARRED, activeBg = StatusAmberBg, activeFg = StatusAmberText) {
                        onFilterChange(SessionFilter.STARRED)
                    }
                }

                val filtered = remember(device.recent, pendingMap, stars, filter, q, sessionProjectNames) {
                    device.recent.filter { s ->
                        val sid = s.str("id")
                        val matchesFilter = when (filter) {
                            SessionFilter.ALL -> true
                            SessionFilter.RUNNING -> s.bool("running") == true
                            SessionFilter.PENDING -> pendingMap[RemoteBridge.promptKey(device.id, sid)].orEmpty().isNotEmpty()
                            SessionFilter.STARRED -> stars.containsKey(sid)
                        }
                        if (!matchesFilter) return@filter false
                        if (q.isEmpty()) return@filter true
                        s.str("title").contains(q, ignoreCase = true) ||
                            sessionProjectNames[sid].orEmpty().contains(q, ignoreCase = true)
                    }.sortedWith(
                        compareByDescending<JsonObject> { stars.containsKey(it.str("id")) }
                            .thenByDescending { pendingMap[RemoteBridge.promptKey(device.id, it.str("id"))].orEmpty().size }
                            .thenByDescending { it.bool("running") == true }
                            .thenByDescending { it.long("updatedAt") ?: 0L },
                    )
                }

                Spacer(Modifier.height(4.dp))
                if (filtered.isEmpty()) {
                    EmptyStateView(
                        glyph = if (q.isNotEmpty()) "⌕" else if (filter == SessionFilter.STARRED) "☆" else "›_",
                        title = when {
                            q.isNotEmpty() -> "未找到匹配的会话"
                            filter == SessionFilter.STARRED -> "暂无收藏的会话"
                            filter == SessionFilter.RUNNING -> "当前没有运行中的会话"
                            filter == SessionFilter.PENDING -> "太棒了，暂无待审批事项"
                            else -> "暂无最近会话"
                        },
                        subtitle = if (q.isNotEmpty() || filter != SessionFilter.ALL) "可清除筛选查看全部会话" else "下拉可重新同步电脑端状态",
                        actionLabel = if (q.isNotEmpty() || filter != SessionFilter.ALL) "显示全部" else null,
                        onAction = { onKeywordChange(""); onFilterChange(SessionFilter.ALL) },
                    )
                }
                val allGrouped = filtered.sortedWith(
                    compareBy<JsonObject> {
                        when (sessionTimeGroup(it.long("updatedAt"), it.bool("running") == true)) {
                            "进行中" -> 0
                            "今天" -> 1
                            "昨天" -> 2
                            else -> 3
                        }
                    }.thenByDescending { pendingMap[RemoteBridge.promptKey(device.id, it.str("id"))].orEmpty().size }
                        .thenByDescending { stars.containsKey(it.str("id")) }
                        .thenByDescending { it.long("updatedAt") ?: 0L },
                )
                val shown = if (showAllSessions) allGrouped else allGrouped.take(25)
                var prevGroup = ""
                for ((idx, s) in shown.withIndex()) {
                    val sid = s.str("id")
                    val title = s.str("title").ifEmpty { "未命名会话" }
                    val projName = sessionProjectNames[sid].orEmpty()
                    val pendingCount = pendingMap[RemoteBridge.promptKey(device.id, sid)].orEmpty().size
                    val isRunning = s.bool("running") == true
                    val hasDraft = sid in draftIds
                    val grp = sessionTimeGroup(s.long("updatedAt"), isRunning)
                    val timeText = fmtDateTime(s.long("updatedAt"))
                    val subText = (if (projName.isNotBlank()) "$projName · " else "") + timeText
                    val tid = threadUuidFromSessionId(sid)
                    Column {
                        if (grp != prevGroup) {
                            prevGroup = grp
                            Text(
                                grp,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (grp == "进行中") StatusGreenText else TextMuted,
                                modifier = Modifier.padding(top = if (idx == 0) 4.dp else 10.dp, bottom = 3.dp, start = 4.dp),
                            )
                        }
                        Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .combinedClickable(
                                    onClick = { onOpenSession(sid, title) },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        menuForSid = sid
                                    },
                                )
                                .padding(vertical = 9.dp, horizontal = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(
                                        when {
                                            pendingCount > 0 -> StatusAmberBg
                                            isRunning -> StatusGreenBg
                                            else -> StatusBlueBg
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    title.take(1).uppercase(),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = when {
                                        pendingCount > 0 -> StatusAmberText
                                        isRunning -> StatusGreenText
                                        else -> PrimaryBlue
                                    },
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    title,
                                    fontSize = 14.sp,
                                    color = TextMain,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(3.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        subText,
                                        fontSize = 11.sp,
                                        color = TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (hasDraft) {
                                        Spacer(Modifier.width(6.dp))
                                        StatusPill("草稿", StatusAmberBg, StatusAmberText, fontSize = 9.5.sp)
                                    }
                                    if (pendingCount > 0) {
                                        Spacer(Modifier.width(6.dp))
                                        StatusPill("待审批 $pendingCount", StatusAmberBadgeBg, StatusAmberText)
                                    } else if (isRunning) {
                                        Spacer(Modifier.width(6.dp))
                                        Surface(shape = RoundedCornerShape(7.dp), color = StatusGreenBg) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            ) {
                                                PulsingDot(color = SuccessGreen, size = 5.dp, active = true)
                                                Spacer(Modifier.width(4.dp))
                                                Text("进行中", fontSize = 10.sp, color = StatusGreenText, fontWeight = FontWeight.Medium)
                                            }
                                        }
                                    }
                                }
                            }
                            val starred = stars.containsKey(sid)
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onToggleStar(sid, title)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (starred) "★" else "☆",
                                    fontSize = 16.sp,
                                    color = if (starred) StatusAmberText else SubtleChevron,
                                )
                            }
                            if (tid != null && device.accountBridge) {
                                Surface(
                                    shape = PillShape,
                                    color = StatusBlueBg,
                                    border = BorderStroke(1.dp, StatusBlueBorder),
                                    modifier = Modifier.clickable { onQuickSwitch(tid, title) },
                                ) {
                                    Text(
                                        "切号",
                                        fontSize = 11.sp,
                                        color = PrimaryBlue,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    )
                                }
                            } else {
                                Text("›", fontSize = 18.sp, color = SubtleChevron, modifier = Modifier.padding(start = 2.dp))
                            }
                        }
                        DropdownMenu(expanded = menuForSid == sid, onDismissRequest = { menuForSid = null }) {
                            DropdownMenuItem(
                                text = { Text(if (stars.containsKey(sid)) "取消星标" else "设为星标", fontSize = 13.sp) },
                                onClick = { menuForSid = null; onToggleStar(sid, title) },
                            )
                            DropdownMenuItem(
                                text = { Text("重命名会话", fontSize = 13.sp) },
                                onClick = { menuForSid = null; onRequestRename(sid, title) },
                            )
                            if (tid != null && device.accountBridge) {
                                DropdownMenuItem(
                                    text = { Text("查看用量", fontSize = 13.sp) },
                                    onClick = { menuForSid = null; onOpenUsage(tid, title) },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("归档会话", fontSize = 13.sp, color = DangerRed) },
                                onClick = { menuForSid = null; onRequestArchive(sid, title) },
                            )
                        }
                        }
                        if (idx < shown.size - 1) {
                            HorizontalDivider(thickness = 0.5.dp, color = DividerSoft)
                        }
                    }
                }
                if (allGrouped.size > 25) {
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(PillShape)
                            .background(SurfaceSubtle)
                            .clickable { showAllSessions = !showAllSessions }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (showAllSessions) "收起至前 25 条 ▲" else "展开全部（还有 ${allGrouped.size - 25} 条）▼",
                            fontSize = 12.sp,
                            color = PrimaryBlue,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            } else {
                val q = keyword.trim()
                val projects = remember(device.projects, q) {
                    if (q.isEmpty()) device.projects
                    else device.projects.filter { it.str("name").contains(q, ignoreCase = true) }
                }
                Spacer(Modifier.height(4.dp))
                if (projects.isEmpty()) {
                    EmptyStateView(
                        glyph = "⌂",
                        title = if (q.isNotEmpty()) "未找到匹配的项目" else "暂无项目",
                        subtitle = if (q.isNotEmpty()) "请尝试其他关键词" else "下拉可重新同步项目列表",
                    )
                }
                for ((idx, p) in projects.withIndex()) {
                    val pid = p.str("id")
                    val pname = p.str("name").ifEmpty { "未分组项目" }
                    val sessList = p.arr("sessions") ?: emptyList()
                    val runningCount = sessList.count { (it as? JsonObject)?.bool("running") == true }
                    val projPending = sessList.sumOf { el ->
                        (el as? JsonObject)?.let { pendingMap[RemoteBridge.promptKey(device.id, it.str("id"))].orEmpty().size } ?: 0
                    }
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onOpenProject(pid, pname) }
                                .padding(vertical = 10.dp, horizontal = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(StatusBlueBg),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Home, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    pname,
                                    fontSize = 14.sp,
                                    color = TextMain,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text("${sessList.size} 个会话", fontSize = 11.sp, color = TextMuted)
                            }
                            if (projPending > 0) {
                                StatusPill("待审批 $projPending", StatusAmberBadgeBg, StatusAmberText)
                                Spacer(Modifier.width(6.dp))
                            }
                            if (runningCount > 0) {
                                StatusPill("$runningCount 进行中", StatusGreenBg, StatusGreenText)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text("›", fontSize = 18.sp, color = SubtleChevron)
                        }
                        if (idx < projects.lastIndex) {
                            HorizontalDivider(thickness = 0.5.dp, color = DividerSoft)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterChipPill(
    label: String,
    selected: Boolean,
    activeBg: Color = StatusBlueBg,
    activeFg: Color = PrimaryBlue,
    onClick: () -> Unit,
) {
    Surface(
        shape = PillShape,
        color = if (selected) activeBg else SurfaceSubtle,
        border = if (selected) BorderStroke(1.dp, activeFg.copy(alpha = 0.35f)) else null,
        modifier = Modifier.clickable { onClick() },
    ) {
        Text(
            label,
            fontSize = 11.sp,
            color = if (selected) activeFg else TextMuted,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}
