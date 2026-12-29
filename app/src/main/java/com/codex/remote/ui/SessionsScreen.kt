package com.codex.remote.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codex.remote.net.RemoteBridge
import com.codex.remote.protocol.arr
import com.codex.remote.protocol.bool
import com.codex.remote.protocol.long
import com.codex.remote.protocol.str
import com.codex.remote.protocol.strOrNull
import com.codex.remote.protocol.threadUuidFromSessionId
import com.codex.remote.settings.SettingsRepo
import com.codex.remote.ui.components.SwitchAccountDialog
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private enum class ProjFilter { ALL, RUNNING, PENDING, STARRED }

private val PROJ_STARTERS = listOf(
    "查看当前状态与改动",
    "运行测试并修复问题",
    "先给出实现计划",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsScreen(
    bridge: RemoteBridge,
    deviceId: String,
    projectId: String,
    projectName: String,
    onBack: () -> Unit,
    onOpenSession: (sessionId: String, title: String) -> Unit,
) {
    val devices by bridge.devices.collectAsStateWithLifecycle()
    val pendingMap by bridge.pendingPrompts.collectAsStateWithLifecycle()
    val dev = devices.firstOrNull { it.id == deviceId }
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val settings = remember { SettingsRepo.get(context) }
    val scope = rememberCoroutineScope()
    var keyword by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(ProjFilter.ALL) }
    var stars by remember { mutableStateOf(settings.getStars(deviceId)) }
    var switchTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var newDialogOpen by remember { mutableStateOf(false) }
    var newText by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var createError by remember { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }

    val proj = dev?.projects?.firstOrNull { it.str("id") == projectId }
    val all = (proj?.arr("sessions") ?: emptyList()).filterIsInstance<JsonObject>()
    val runningTotal = all.count { it.bool("running") == true }
    val pendingTotal = all.sumOf { pendingMap[RemoteBridge.promptKey(deviceId, it.str("id"))].orEmpty().size }
    val pendingSessCount = all.count { pendingMap[RemoteBridge.promptKey(deviceId, it.str("id"))].orEmpty().isNotEmpty() }
    val starredCount = all.count { stars.containsKey(it.str("id")) }

    val rows = remember(all, filter, keyword, stars, pendingMap) {
        val q = keyword.trim()
        all.filter { s ->
            val sid = s.str("id")
            when (filter) {
                ProjFilter.ALL -> true
                ProjFilter.RUNNING -> s.bool("running") == true
                ProjFilter.PENDING -> pendingMap[RemoteBridge.promptKey(deviceId, sid)].orEmpty().isNotEmpty()
                ProjFilter.STARRED -> stars.containsKey(sid)
            }
        }.filter {
            q.isEmpty() || it.str("title").contains(q, ignoreCase = true) ||
                stars[it.str("id")].orEmpty().contains(q, ignoreCase = true)
        }.sortedWith(
            compareByDescending<JsonObject> { stars.containsKey(it.str("id")) }
                .thenByDescending { pendingMap[RemoteBridge.promptKey(deviceId, it.str("id"))].orEmpty().size }
                .thenByDescending { it.bool("running") == true }
                .thenByDescending { it.long("updatedAt") ?: 0L },
        )
    }

    Scaffold(
        topBar = {
            Column(modifier = Modifier.background(HeaderSoftGradient)) {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                proj?.str("name")?.ifEmpty { projectName } ?: projectName.ifEmpty { "项目会话" },
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                listOf(dev?.name.orEmpty(), "共 ${all.size} 个会话").filter { it.isNotEmpty() }.joinToString(" · "),
                                fontSize = 11.sp,
                                color = TextMuted,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = PrimaryBlue)
                        }
                    },
                    actions = {
                        Surface(
                            shape = PillShape,
                            color = StatusBlueBg,
                            border = BorderStroke(1.dp, StatusBlueBorder),
                            modifier = Modifier.clickable(enabled = proj != null && !creating) {
                                createError = ""
                                newDialogOpen = true
                            },
                        ) {
                            Text(
                                "+ 新会话",
                                fontSize = 12.sp,
                                color = PrimaryBlue,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                        Spacer(Modifier.width(2.dp))
                        IconButton(onClick = { bridge.refresh() }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "刷新", tint = PrimaryBlue)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
                HorizontalDivider(thickness = 1.dp, color = BorderLight)
            }
        },
        containerColor = BgLight,
    ) { inner ->
        Column(modifier = Modifier.fillMaxSize().padding(inner)) {
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                placeholder = { Text("搜索会话标题…", fontSize = 13.sp, color = TextMuted) },
                leadingIcon = {
                    Icon(Icons.Filled.Search, contentDescription = null, tint = TextMuted, modifier = Modifier.size(18.dp))
                },
                trailingIcon = {
                    if (keyword.isNotEmpty()) {
                        IconButton(onClick = { keyword = "" }) {
                            Icon(Icons.Filled.Clear, contentDescription = "清除", tint = TextMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                shape = PillShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = PrimaryBlue,
                    unfocusedBorderColor = BorderLight,
                    focusedContainerColor = SurfaceInput,
                    unfocusedContainerColor = CardWhite,
                    cursorColor = PrimaryBlue,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                ),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProjChip("全部 ${all.size}", filter == ProjFilter.ALL) { filter = ProjFilter.ALL }
                ProjChip("进行中 $runningTotal", filter == ProjFilter.RUNNING, StatusGreenBg, StatusGreenText) { filter = ProjFilter.RUNNING }
                ProjChip("待处理 $pendingSessCount", filter == ProjFilter.PENDING, StatusAmberBg, StatusAmberText) { filter = ProjFilter.PENDING }
                ProjChip("★ 收藏 $starredCount", filter == ProjFilter.STARRED, StatusAmberBg, StatusAmberText) { filter = ProjFilter.STARRED }
            }
            if (pendingTotal > 0) {
                Surface(
                    shape = InnerCardShape,
                    color = StatusAmberBg,
                    border = BorderStroke(1.dp, StatusAmberBorder),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                    ) {
                        PulsingDot(color = WarnAmber, size = 7.dp, active = true)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "有 $pendingTotal 项待审批 / 待回答，已置顶显示",
                            fontSize = 12.sp,
                            color = StatusAmberStrongText,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    refreshing = true
                    bridge.refresh()
                    scope.launch { delay(900); refreshing = false }
                },
                modifier = Modifier.fillMaxSize(),
            ) {
                if (rows.isEmpty()) {
                    EmptyStateView(
                        glyph = if (keyword.isNotBlank()) "⌕" else "›_",
                        title = if (keyword.isBlank() && filter == ProjFilter.ALL) "当前项目暂无会话" else "没有匹配的会话",
                        subtitle = if (keyword.isBlank() && filter == ProjFilter.ALL) "点击右上角「+ 新会话」立即发起对话" else "可清除筛选条件查看全部",
                        actionLabel = if (keyword.isNotBlank() || filter != ProjFilter.ALL) "显示全部" else if (proj != null) "新建会话" else null,
                        onAction = {
                            if (keyword.isNotBlank() || filter != ProjFilter.ALL) {
                                keyword = ""; filter = ProjFilter.ALL
                            } else {
                                createError = ""; newDialogOpen = true
                            }
                        },
                    )
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
                ) {
                    items(count = rows.size, key = { rows[it].str("id") }) { idx ->
                        val s = rows[idx]
                        val sid = s.str("id")
                        val title = s.str("title").ifEmpty { "未命名会话" }
                        val tid = threadUuidFromSessionId(sid)
                        val pendingCount = pendingMap[RemoteBridge.promptKey(deviceId, sid)].orEmpty().size
                        val isRunning = s.bool("running") == true
                        Surface(
                            shape = InnerCardShape,
                            color = CardWhite,
                            border = SoftBorder,
                            modifier = Modifier.fillMaxWidth().softCardShadow(1.dp).clip(InnerCardShape),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenSession(sid, title) }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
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
                                Spacer(Modifier.width(11.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        title,
                                        fontSize = 14.5.sp,
                                        color = TextMain,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(fmtDateTime(s.long("updatedAt")), fontSize = 11.sp, color = TextMuted)
                                        if (pendingCount > 0) {
                                            Spacer(Modifier.width(8.dp))
                                            StatusPill("待审批 $pendingCount", StatusAmberBadgeBg, StatusAmberText)
                                        } else if (isRunning) {
                                            Spacer(Modifier.width(8.dp))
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
                                        stars = settings.setStar(deviceId, sid, if (starred) "" else title)
                                    },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        if (starred) "★" else "☆",
                                        fontSize = 16.sp,
                                        color = if (starred) StatusAmberText else SubtleChevron,
                                    )
                                }
                                if (tid != null && (dev?.accountBridge != false)) {
                                    Surface(
                                        shape = PillShape,
                                        color = StatusBlueBg,
                                        border = BorderStroke(1.dp, StatusBlueBorder),
                                        modifier = Modifier.clickable { switchTarget = tid to title },
                                    ) {
                                        Text(
                                            "切号",
                                            fontSize = 11.5.sp,
                                            color = PrimaryBlue,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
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

    if (newDialogOpen) {
        AlertDialog(
            onDismissRequest = { if (!creating) newDialogOpen = false },
            containerColor = CardWhite,
            title = { Text("新建会话", color = TextMain, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        "项目：${proj?.str("name")?.ifEmpty { projectName } ?: projectName}",
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                    Spacer(Modifier.height(10.dp))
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
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (s in PROJ_STARTERS) {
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
                        Spacer(Modifier.height(8.dp))
                        Text(createError, fontSize = 12.sp, color = DangerRed)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !creating && newText.isNotBlank() && proj != null,
                    onClick = {
                        val text = newText.trim()
                        val pid = proj?.str("id").orEmpty()
                        if (text.isEmpty() || pid.isEmpty() || creating) return@TextButton
                        creating = true
                        createError = ""
                        scope.launch {
                            try {
                                val res = bridge.rawCommand(
                                    deviceId = deviceId,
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
                                    onOpenSession(sid, text.take(24))
                                } else {
                                    createError = "创建结果未返回会话编号，请关闭后刷新会话列表核对是否已创建"
                                }
                            } catch (e: Exception) {
                                creating = false
                                createError = (e.message ?: "创建失败") + "（未确认创建结果，请稍后刷新列表查看是否已创建，避免重复提交）"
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

    val st = switchTarget
    if (st != null) {
        SwitchAccountDialog(
            bridge = bridge, deviceId = deviceId, threadId = st.first, sessionTitle = st.second,
            onDismiss = { switchTarget = null },
        )
    }
}

@Composable
private fun ProjChip(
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
