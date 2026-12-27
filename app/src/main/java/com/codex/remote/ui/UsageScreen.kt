package com.codex.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codex.remote.net.RemoteBridge
import com.codex.remote.protocol.*
import com.codex.remote.ui.components.SwitchAccountDialog
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

private data class MetricCard(val title: String, val value: String, val sub: String)
private data class LogRowUi(
    val id: String, val ok: Boolean, val statusText: String, val timeText: String,
    val model: String, val accountName: String, val latencyText: String, val tokenText: String, val error: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsageScreen(
    bridge: RemoteBridge,
    deviceId: String,
    threadId: String,
    title: String,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val devices by bridge.devices.collectAsStateWithLifecycle()
    val dev = devices.firstOrNull { it.id == deviceId }

    var tab by remember { mutableIntStateOf(0) }
    var scopeMode by remember { mutableStateOf(if (threadId.isNotEmpty()) "chat" else "service") }
    var period by remember { mutableStateOf("week") }

    var loadingOv by remember { mutableStateOf(false) }
    var metrics by remember { mutableStateOf<List<MetricCard>>(emptyList()) }
    var ovUnavailable by remember { mutableStateOf("") }
    var sessionInfo by remember { mutableStateOf("") }
    var incomplete by remember { mutableStateOf(false) }
    var selectedSummary by remember { mutableStateOf("自动选择") }

    var loadingLogs by remember { mutableStateOf(false) }
    var logsRows by remember { mutableStateOf<List<LogRowUi>>(emptyList()) }
    var logsCursor by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf("") }

    var switchDialogOpen by remember { mutableStateOf(false) }
    var pickThread by remember { mutableStateOf(threadId) }

    suspend fun loadOverview() {
        loadingOv = true
        error = ""
        try {
            val params = buildJsonObject {
                put("scope", scopeMode)
                put("period", period)
                put("driver", "codex")
                put("page", 0)
                put("includeAccounts", true)
                if (pickThread.isNotEmpty()) put("threadId", pickThread)
            }
            val res = bridge.accountBridge(deviceId, "overview", params)
            val ov = res.obj("overview")
            val acc = res.obj("accounts")
            val sel = ov?.obj("accountChoice")?.obj("selected") ?: acc?.obj("accountChoice")?.obj("selected")
            selectedSummary = if (sel != null) (sel.str("name").ifEmpty { "已选账号" } + if (sel.str("plan").isNotEmpty()) " (${if (sel.str("plan") == "API_KEY") "API" else sel.str("plan")})" else "") else "自动选择"

            if (ov != null && ov.bool("available") == false) {
                val r = ov.str("unavailableReason")
                ovUnavailable = when (r) {
                    "service_unavailable" -> "本地号池统计服务暂不可用（当前会话可能未走本地号池路由）"
                    "statistics_preparing" -> "统计数据准备中，请稍后刷新"
                    "remote_unreachable" -> "远端统计服务暂不可达"
                    else -> "统计数据暂不可用，请稍后刷新"
                }
                metrics = emptyList()
            } else if (ov != null) {
                ovUnavailable = ""
                val sess = ov.obj("session")
                sessionInfo = if (sess != null) {
                    listOfNotNull(
                        sess.strOrNull("accountDisplayName")?.let { "最近使用 $it" },
                        sess.strOrNull("model")?.takeIf { it.isNotEmpty() }?.let { "模型 $it" },
                        sess.long("firstResponseMs")?.let { "首响 ${fmtDuration(it)}" },
                    ).joinToString(" · ")
                } else ""
                val s = ov.obj("summary")
                if (s != null) {
                    val input = s.long("inputTokens") ?: 0
                    val cached = s.long("cachedTokens") ?: 0
                    val reqs = s.long("requests") ?: 0
                    val succ = s.long("successRequests") ?: 0
                    val fail = s.long("failureRequests") ?: 0
                    val cacheRate = if (input > 0) String.format(java.util.Locale.CHINA, "%.1f%%", (cached.toDouble() / input * 100).coerceAtMost(100.0)) else "—"
                    val successRate = if (reqs > 0) String.format(java.util.Locale.CHINA, "%.1f%%", succ.toDouble() / reqs * 100) else "—"
                    val totalTok = s.long("totalTokens") ?: (input + (s.long("outputTokens") ?: 0))
                    val costEl = s["estimatedCostUsd"]
                    val costNum = runCatching { (costEl as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDouble() }.getOrNull()
                    metrics = listOf(
                        MetricCard("请求次数", fmtCount(reqs), "成功率 $successRate · 失败 $fail"),
                        MetricCard("缓存命中率", cacheRate, "缓存 ${fmtTokens(cached)} tokens"),
                        MetricCard("总 Token", fmtTokens(totalTok), "输入 ${fmtTokens(input)} / 输出 ${fmtTokens(s.long("outputTokens") ?: 0)}"),
                        MetricCard("估算价值", if (costNum != null) "$" + String.format(java.util.Locale.CHINA, "%.2f", costNum) else "—", "平均耗时 " + fmtDuration(s.long("averageLatencyMs"))),
                    )
                    incomplete = s.bool("incomplete") == true
                }
            }
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
            loadingOv = false
        }
    }

    suspend fun loadLogs(append: Boolean) {
        if (loadingLogs) return
        loadingLogs = true
        error = ""
        if (!append) { logsRows = emptyList(); logsCursor = null }
        try {
            val params = buildJsonObject {
                put("scope", scopeMode)
                put("period", period)
                put("cursor", if (append) logsCursor else null)
                if (pickThread.isNotEmpty() && scopeMode == "chat") put("threadId", pickThread)
            }
            val res = bridge.accountBridge(deviceId, "logs", params)
            val rows = (res.obj("logs")?.arr("rows") ?: JsonArray(emptyList())).mapIndexedNotNull { i, el ->
                val r = el as? JsonObject ?: return@mapIndexedNotNull null
                val success = r.bool("success") == true
                LogRowUi(
                    id = r.strOrNull("id") ?: "idx-$i-${r.long("timestamp")}",
                    ok = success,
                    statusText = if (success) "成功" else ("失败" + (r.long("httpStatus")?.let { " $it" } ?: "")),
                    timeText = fmtLogTime(r.long("timestamp")),
                    model = r.str("model"),
                    accountName = r.strOrNull("accountDisplayName") ?: "未知账号",
                    latencyText = "耗时 ${fmtDuration(r.long("latencyMs"))} · 首响 ${fmtDuration(r.long("firstResponseMs"))}",
                    tokenText = "输入 ${fmtTokens(r.long("inputTokens") ?: 0)} · 输出 ${fmtTokens(r.long("outputTokens") ?: 0)} · 缓存 ${fmtTokens(r.long("cachedTokens") ?: 0)}",
                    error = if (!success) r.str("errorMessage") else "",
                )
            }
            if (append) {
                val seen = logsRows.map { it.id }.toHashSet()
                logsRows = logsRows + rows.filter { !seen.contains(it.id) }
            } else logsRows = rows
            logsCursor = res.obj("logs")?.strOrNull("nextCursor")?.takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
            loadingLogs = false
        }
    }

    LaunchedEffect(tab, scopeMode, period) {
        if (tab == 1) loadOverview()
        else if (tab == 2 && logsRows.isEmpty()) loadLogs(false)
    }

    Scaffold(
        topBar = {
            Column(modifier = Modifier.background(HeaderSoftGradient)) {
                TopAppBar(
                    title = {
                        Column {
                            Text("用量与账号", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextMain)
                            Text(if (title.isNotEmpty()) "$title · ${dev?.name ?: ""}" else (dev?.name ?: ""), fontSize = 11.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = PrimaryBlue) } },
                    actions = {
                        IconButton(onClick = {
                            scope.launch {
                                if (tab == 1) loadOverview() else if (tab == 2) loadLogs(false)
                                else bridge.refresh()
                            }
                        }) { Icon(Icons.Filled.Refresh, contentDescription = "刷新", tint = PrimaryBlue) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
                HorizontalDivider(thickness = 1.dp, color = BorderLight)
            }
        },
        containerColor = BgLight,
    ) { inner ->
        Column(modifier = Modifier.fillMaxSize().padding(inner)) {
            TabRow(selectedTabIndex = tab, containerColor = CardWhite, contentColor = PrimaryBlue) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("切换账号", fontSize = 13.5.sp) })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("用量统计", fontSize = 13.5.sp) })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("请求记录", fontSize = 13.5.sp) })
            }

            if (tab == 0) {
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp)) {
                    Text("选择要切号的会话（只影响该会话后续请求）：", fontSize = 13.sp, color = TextMuted)
                    val localSessions = (dev?.recent ?: emptyList()).filter { threadUuidFromSessionId(it.str("id")) != null }
                    if (pickThread.isEmpty() && localSessions.isNotEmpty()) pickThread = threadUuidFromSessionId(localSessions.first().str("id")) ?: ""
                    Spacer(Modifier.height(8.dp))
                    if (localSessions.isNotEmpty()) {
                        Surface(shape = InnerCardShape, color = CardWhite, border = SoftBorder, modifier = Modifier.fillMaxWidth().softCardShadow(1.dp)) {
                            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                localSessions.take(20).forEach { s ->
                                    val sid = s.str("id")
                                    val st = threadUuidFromSessionId(sid) ?: return@forEach
                                    val sel = pickThread == st
                                    Row(
                                        modifier = Modifier.fillMaxWidth().clickable { pickThread = st }.background(if (sel) Color(0xFFF0F7FF) else Color.Transparent).padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(selected = sel, onClick = { pickThread = st })
                                        Spacer(Modifier.width(4.dp))
                                        Text(s.str("title").ifEmpty { "未命名会话" }, fontSize = 13.5.sp, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    } else {
                        Text("未找到可切号的本地会话（请先在会话内打开切号功能）。", fontSize = 13.sp, color = TextMuted, modifier = Modifier.padding(vertical = 12.dp))
                    }
                    Spacer(Modifier.height(16.dp))
                    val canSwitch = pickThread.isNotEmpty() && (dev?.accountBridge != false)
                    Box(
                        modifier = Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (canSwitch) BrandButtonGradient else Brush.linearGradient(listOf(Color(0xFFE2E8F0), Color(0xFFE2E8F0))))
                            .clickable(enabled = canSwitch) { switchDialogOpen = true },
                        contentAlignment = Alignment.Center,
                    ) { Text("打开「${title.ifEmpty { "会话" }}」账号切换", fontSize = 15.sp, color = if (canSwitch) Color.White else Color(0xFF94A3B8), fontWeight = FontWeight.SemiBold) }
                    if (dev != null && !dev.accountBridge) {
                        Spacer(Modifier.height(8.dp))
                        Text("该电脑 Cockpit 版本未内置切号功能，请升级到 v1.6.11 及以上。", color = WarnAmber, fontSize = 12.sp)
                    }
                }
            }

            if (tab == 1) {
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val canChat = pickThread.isNotEmpty()
                            FilterChip(selected = scopeMode == "chat" && canChat, onClick = { if (canChat) scopeMode = "chat" }, label = { Text("当前会话", fontSize = 12.sp) }, enabled = canChat)
                            FilterChip(selected = scopeMode == "service", onClick = { scopeMode = "service" }, label = { Text("全部服务", fontSize = 12.sp) })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = period == "today", onClick = { period = "today" }, label = { Text("今日", fontSize = 12.sp) })
                            FilterChip(selected = period == "week", onClick = { period = "week" }, label = { Text("近 7 天", fontSize = 12.sp) })
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Surface(shape = InnerCardShape, color = CardWhite, border = SoftBorder, modifier = Modifier.fillMaxWidth().softCardShadow(1.dp)) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text("当前后续账号", fontSize = 12.sp, color = TextMuted)
                            Text(selectedSummary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.padding(top = 4.dp))
                            if (sessionInfo.isNotEmpty()) { Spacer(Modifier.height(6.dp)); Text(sessionInfo, fontSize = 12.sp, color = TextMuted) }
                            if (incomplete) { Spacer(Modifier.height(6.dp)); Text("部分数据仍在汇总中", fontSize = 11.5.sp, color = WarnAmber) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    if (loadingOv) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp))
                        Spacer(Modifier.height(10.dp))
                    }
                    if (ovUnavailable.isNotEmpty()) {
                        Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFFFEF3C7), modifier = Modifier.fillMaxWidth()) {
                            Text(ovUnavailable, fontSize = 13.sp, color = Color(0xFFB45309), modifier = Modifier.padding(14.dp))
                        }
                    }
                    metrics.chunked(2).forEach { pair ->
                        Row(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (m in pair) {
                                Surface(shape = InnerCardShape, color = CardWhite, border = SoftBorder, modifier = Modifier.weight(1f).softCardShadow(1.dp)) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        Box(modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)).background(BrandGradient))
                                        Column(modifier = Modifier.padding(12.dp)) {
                                            Text(m.title, fontSize = 12.sp, color = TextMuted)
                                            Spacer(Modifier.height(6.dp))
                                            Text(m.value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextMain, maxLines = 1)
                                            Spacer(Modifier.height(4.dp))
                                            Text(m.sub, fontSize = 11.sp, color = TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    if (error.isNotEmpty()) Text(error, color = DangerRed, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }

            if (tab == 2) {
                Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = scopeMode == "chat" && pickThread.isNotEmpty(), onClick = { if (pickThread.isNotEmpty()) scopeMode = "chat" }, label = { Text("当前会话", fontSize = 12.sp) })
                        FilterChip(selected = scopeMode == "service", onClick = { scopeMode = "service" }, label = { Text("全部服务", fontSize = 12.sp) })
                        Spacer(Modifier.weight(1f))
                        FilterChip(selected = period == "today", onClick = { period = "today" }, label = { Text("今日", fontSize = 12.sp) })
                        FilterChip(selected = period == "week", onClick = { period = "week" }, label = { Text("近 7 天", fontSize = 12.sp) })
                    }
                    if (error.isNotEmpty()) Text(error, color = DangerRed, fontSize = 12.sp)
                    LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                        items(count = logsRows.size, key = { logsRows[it].id }) { idx ->
                            val r = logsRows[idx]
                            Surface(shape = InnerCardShape, color = CardWhite, border = SoftBorder, modifier = Modifier.fillMaxWidth().softCardShadow(1.dp)) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(r.timeText, fontSize = 12.sp, color = TextMain, fontWeight = FontWeight.Medium)
                                        Spacer(Modifier.width(8.dp))
                                        Text(r.statusText, fontSize = 11.5.sp, color = if (r.ok) SuccessGreen else DangerRed, fontWeight = FontWeight.Medium)
                                        Spacer(Modifier.weight(1f))
                                        Text(r.accountName, fontSize = 12.sp, color = PrimaryBlue, maxLines = 1)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text("模型 ${r.model.ifEmpty { "—" }}", fontSize = 12.sp, color = TextMain)
                                    Text(r.latencyText, fontSize = 11.5.sp, color = TextMuted, modifier = Modifier.padding(top = 3.dp))
                                    Text(r.tokenText, fontSize = 11.5.sp, color = TextMuted, modifier = Modifier.padding(top = 2.dp))
                                    if (r.error.isNotEmpty()) Text(r.error, fontSize = 11.5.sp, color = DangerRed, modifier = Modifier.padding(top = 4.dp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        item {
                            if (logsCursor != null) {
                                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                    OutlinedButton(onClick = { scope.launch { loadLogs(true) } }, enabled = !loadingLogs) { Text(if (loadingLogs) "加载中…" else "加载更多") }
                                }
                            } else if (!loadingLogs && logsRows.isNotEmpty()) {
                                Text("没有更多记录了", fontSize = 12.sp, color = TextMuted, modifier = Modifier.fillMaxWidth().wrapContentSize(Alignment.Center))
                            } else if (loadingLogs) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
    }

    if (switchDialogOpen && pickThread.isNotEmpty()) {
        SwitchAccountDialog(
            bridge = bridge, deviceId = deviceId, threadId = pickThread, sessionTitle = title.ifEmpty { "会话" },
            onDismiss = { switchDialogOpen = false },
            onSwitched = { scope.launch { loadOverview() } },
        )
    }
}
