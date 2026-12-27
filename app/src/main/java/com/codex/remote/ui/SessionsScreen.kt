package com.codex.remote.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codex.remote.net.RemoteBridge
import com.codex.remote.settings.SettingsRepo
import com.codex.remote.protocol.arr
import com.codex.remote.protocol.bool
import com.codex.remote.protocol.long
import com.codex.remote.protocol.str
import com.codex.remote.protocol.strOrNull
import com.codex.remote.protocol.threadUuidFromSessionId
import com.codex.remote.ui.components.SwitchAccountDialog
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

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
    val settings = remember { SettingsRepo.get(context) }
    val scope = rememberCoroutineScope()
    var keyword by remember { mutableStateOf("") }
    var onlyStars by remember { mutableStateOf(false) }
    var stars by remember { mutableStateOf(settings.getStars(deviceId)) }
    var switchTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var newDialogOpen by remember { mutableStateOf(false) }
    var newText by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var createError by remember { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }

    val proj = dev?.projects?.firstOrNull { (it as? kotlinx.serialization.json.JsonObject)?.str("id") == projectId }
    val all = (proj?.arr("sessions") ?: emptyList()).filterIsInstance<kotlinx.serialization.json.JsonObject>()
    val rows = all
        .filter { !onlyStars || stars.containsKey(it.str("id")) }
        .filter { keyword.isBlank() || it.str("title").contains(keyword.trim(), ignoreCase = true) || stars[it.str("id")].orEmpty().contains(keyword.trim(), ignoreCase = true) }
        .sortedWith(
            compareByDescending<kotlinx.serialization.json.JsonObject> { stars.containsKey(it.str("id")) }
                .thenByDescending { pendingMap[RemoteBridge.promptKey(deviceId, it.str("id"))].orEmpty().size }
                .thenByDescending { it.bool("running") == true }
                .thenByDescending { it.long("updatedAt") ?: 0L }
        )
    val pendingTotal = all.sumOf { pendingMap[RemoteBridge.promptKey(deviceId, it.str("id"))].orEmpty().size }

    Scaffold(
        topBar = {
            Column(modifier = Modifier.background(HeaderSoftGradient)) {
                TopAppBar(
                    title = {
                        Column {
                            Text(proj?.str("name")?.ifEmpty { projectName } ?: projectName.ifEmpty { "项目会话" }, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(dev?.name ?: "", fontSize = 11.sp, color = TextMuted)
                        }
                    },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = PrimaryBlue) } },
                    actions = {
                        Surface(
                            shape = PillShape,
                            color = StatusBlueBg,
                            border = BorderStroke(1.dp, StatusBlueBorder),
                            modifier = Modifier.clickable(enabled = proj != null && !creating) { createError = ""; newDialogOpen = true },
                        ) {
                            Text("+ 新会话", fontSize = 12.sp, color = PrimaryBlue, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        IconButton(onClick = { bridge.refresh() }) { Icon(Icons.Filled.Refresh, contentDescription = "刷新", tint = PrimaryBlue) }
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
                value = keyword, onValueChange = { keyword = it },
                placeholder = { Text("搜索会话标题…", fontSize = 13.sp, color = Color(0xFF94A3B8)) },
                singleLine = true,
                trailingIcon = {
                    if (keyword.isNotEmpty()) {
                        TextButton(onClick = { keyword = "" }) { Text("清除", fontSize = 12.sp) }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                shape = PillShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = PrimaryBlue,
                    unfocusedBorderColor = BorderLight,
                    focusedContainerColor = CardWhite,
                    unfocusedContainerColor = CardWhite,
                    cursorColor = PrimaryBlue,
                ),
            )
            Row(
                modifier = Modifier.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = PillShape,
                    color = if (onlyStars) StatusAmberBg else StatusSlateBg,
                    border = if (onlyStars) BorderStroke(1.dp, StatusAmberBorder) else null,
                    modifier = Modifier.clickable { onlyStars = !onlyStars },
                ) {
                    Text(
                        if (onlyStars) "★ 只看收藏" else "☆ 收藏筛选",
                        fontSize = 11.sp,
                        color = if (onlyStars) StatusAmberText else TextMuted,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
                if (stars.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text("已收藏 ${stars.size}", fontSize = 10.5.sp, color = TextMuted)
                }
            }
            if (pendingTotal > 0) {
                Surface(
                    shape = InnerCardShape,
                    color = StatusAmberBg,
                    border = BorderStroke(1.dp, StatusAmberBorder),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp)) {
                        Box(Modifier.size(7.dp).background(Color(0xFFF59E0B), CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "有 $pendingTotal 项待审批 / 待回答，已置顶",
                            fontSize = 12.sp, color = Color(0xFF92400E), fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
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
                Box(modifier = Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    Text(if (keyword.isBlank()) "当前暂无会话（或正在同步…）" else "没有匹配的会话", color = TextMuted, fontSize = 14.sp)
                }
            }
            LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
                items(count = rows.size, key = { rows[it].str("id") }) { idx ->
                    val s = rows[idx]
                    val sid = s.str("id")
                    val title = s.str("title").ifEmpty { "未命名会话" }
                    val tid = threadUuidFromSessionId(sid)
                    val pendingCount = pendingMap[RemoteBridge.promptKey(deviceId, sid)].orEmpty().size
                    Surface(
                        shape = InnerCardShape, color = CardWhite, border = SoftBorder,
                        modifier = Modifier.fillMaxWidth().softCardShadow(1.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { onOpenSession(sid, title) }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(
                                    if (pendingCount > 0) StatusAmberBg else if (s.bool("running") == true) StatusGreenBg else StatusBlueBg,
                                ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    title.take(1).uppercase(), fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                    color = if (pendingCount > 0) StatusAmberText else if (s.bool("running") == true) StatusGreenText else PrimaryBlue,
                                )
                            }
                            Spacer(Modifier.width(11.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(title, fontSize = 14.5.sp, color = TextMain, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(fmtDateTime(s.long("updatedAt")), fontSize = 11.sp, color = TextMuted)
                                    if (pendingCount > 0) {
                                        Spacer(Modifier.width(8.dp))
                                        StatusPill("待审批 $pendingCount", Color(0xFFFEF3C7), StatusAmberText)
                                    } else if (s.bool("running") == true) {
                                        Spacer(Modifier.width(8.dp))
                                        StatusPill("进行中", StatusGreenBg, StatusGreenText)
                                    }
                                }
                            }
                            val starred = stars.containsKey(sid)
                            Box(
                                modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp))
                                    .clickable { stars = settings.setStar(deviceId, sid, if (starred) "" else title) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (starred) "★" else "☆", fontSize = 16.sp,
                                    color = if (starred) StatusAmberText else Color(0xFFCBD5E1),
                                )
                            }
                            if (tid != null && (dev?.accountBridge != false)) {
                                Surface(shape = PillShape, color = StatusBlueBg, modifier = Modifier.clickable { switchTarget = tid to title }) {
                                    Text("切号", fontSize = 11.5.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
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
            title = { Text("新建会话") },
            text = {
                Column {
                    Text("项目：${proj?.str("name")?.ifEmpty { projectName } ?: projectName}", fontSize = 12.sp, color = TextMuted)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = newText,
                        onValueChange = { newText = it },
                        placeholder = { Text("输入第一条指令，发送后立即开始…", fontSize = 13.sp) },
                        enabled = !creating,
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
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
                                    deviceId = deviceId, projectId = pid,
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
                ) { Text(if (creating) "创建中…" else "创建并开始", color = PrimaryBlue) }
            },
            dismissButton = {
                TextButton(enabled = !creating, onClick = { newDialogOpen = false }) { Text("取消") }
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
