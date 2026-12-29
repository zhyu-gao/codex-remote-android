package com.codex.remote.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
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

private data class MetricCard(
    val title: String,
    val value: String,
    val sub: String,
    val progress: Float? = null,
    val barColor: Color = Color(0xFF2563EB),
)

private data class TokenBreakdown(
    val cached: Long,
    val freshInput: Long,
    val output: Long,
)

private data class LogRowUi(
    val id: String,
    val ok: Boolean,
    val statusText: String,
    val timeText: String,
    val model: String,
    val accountName: String,
    val latencyText: String,
    val tokenText: String,
    val error: String,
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
    var breakdown by remember { mutableStateOf<TokenBreakdown?>(null) }
    var reqHealth by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var ovUnavailable by remember { mutableStateOf("") }
    var sessionInfo by remember { mutableStateOf("") }
    var incomplete by remember { mutableStateOf(false) }
    var selectedSummary by remember { mutableStateOf("自动选择") }

    var loadingLogs by remember { mutableStateOf(false) }
    var logsRows by remember { mutableStateOf<List<LogRowUi>>(emptyList()) }
    var logsCursor by remember { mutableStateOf<String?>(null) }
    var logFilter by remember { mutableStateOf("all") }
    var expandedLogId by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf("") }

    var switchDialogOpen by remember { mutableStateOf(false) }
    var pickThread by remember { mutableStateOf(threadId) }
    val haptic = LocalHapticFeedback.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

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
            selectedSummary = if (sel != null) {
                sel.str("name").ifEmpty { "已选账号" } +
                    if (sel.str("plan").isNotEmpty()) " (${if (sel.str("plan") == "API_KEY") "API" else sel.str("plan")})" else ""
            } else "自动选择"

            if (ov != null && ov.bool("available") == false) {
                val r = ov.str("unavailableReason")
                ovUnavailable = when (r) {
                    "service_unavailable" -> "本地号池统计服务暂不可用（当前会话可能未走本地号池路由）"
                    "statistics_preparing" -> "统计数据准备中，请稍后刷新"
                    "remote_unreachable" -> "远端统计服务暂不可达"
                    else -> "统计数据暂不可用，请稍后刷新"
                }
                metrics = emptyList()
                breakdown = null
                reqHealth = null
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
                    val input = (s.long("inputTokens") ?: 0L).coerceAtLeast(0L)
                    val cached = (s.long("cachedTokens") ?: 0L).coerceAtLeast(0L)
                    val output = (s.long("outputTokens") ?: 0L).coerceAtLeast(0L)
                    val reqs = s.long("requests") ?: 0L
                    val succ = s.long("successRequests") ?: 0L
                    val fail = s.long("failureRequests") ?: 0L
                    val cachePct = if (input > 0) (cached.toDouble() / input).coerceIn(0.0, 1.0) else null
                    val succPct = if (reqs > 0) (succ.toDouble() / reqs).coerceIn(0.0, 1.0) else null
                    val cacheRate = cachePct?.let { String.format(java.util.Locale.CHINA, "%.1f%%", it * 100) } ?: "—"
                    val successRate = succPct?.let { String.format(java.util.Locale.CHINA, "%.1f%%", it * 100) } ?: "—"
                    val totalTok = s.long("totalTokens") ?: (input + output)
                    val costEl = s["estimatedCostUsd"]
                    val costNum = runCatching { (costEl as? JsonPrimitive)?.content?.toDouble() }.getOrNull()
                    breakdown = if (input + output > 0L) {
                        TokenBreakdown(
                            cached = cached.coerceAtMost(input),
                            freshInput = (input - cached).coerceAtLeast(0L),
                            output = output,
                        )
                    } else null
                    reqHealth = if (succ + fail > 0L) succ to fail else null
                    metrics = listOf(
                        MetricCard("请求次数", fmtCount(reqs), "成功率 $successRate · 失败 $fail", succPct?.toFloat(), Color(0xFF16A34A)),
                        MetricCard("缓存命中率", cacheRate, "缓存 ${fmtTokens(cached)} tokens", cachePct?.toFloat(), Color(0xFF4F46E5)),
                        MetricCard("总 Token", fmtTokens(totalTok), "输入 ${fmtTokens(input)} / 输出 ${fmtTokens(output)}"),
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
                            Text(
                                if (title.isNotEmpty()) "$title · ${dev?.name ?: ""}" else (dev?.name ?: ""),
                                fontSize = 11.sp,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = PrimaryBlue)
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            scope.launch {
                                if (tab == 1) loadOverview() else if (tab == 2) loadLogs(false)
                                else bridge.refresh()
                            }
                        }) {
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
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .background(SurfaceSubtle, RoundedCornerShape(13.dp))
                    .padding(3.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    val labels = listOf("切换账号", "用量统计", "请求记录")
                    labels.forEachIndexed { idx, label ->
                        val sel = tab == idx
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .then(
                                    if (sel) Modifier.shadow(2.dp, RoundedCornerShape(10.dp), ambientColor = SoftShadowColor, spotColor = SoftSpotColor)
                                    else Modifier,
                                )
                                .background(if (sel) CardWhite else Color.Transparent, RoundedCornerShape(10.dp))
                                .clickable {
                                    if (tab != idx) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    tab = idx
                                }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                label,
                                fontSize = 12.5.sp,
                                color = if (sel) PrimaryBlue else TextMuted,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }

            AnimatedContent(
                targetState = tab,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                label = "usage-tabs",
                modifier = Modifier.weight(1f),
            ) { currentTab ->
            if (currentTab == 0) {
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Text("选择要切号的会话（只影响该会话后续请求）：", fontSize = 12.5.sp, color = TextMuted)
                    val localSessions = (dev?.recent ?: emptyList()).filter { threadUuidFromSessionId(it.str("id")) != null }
                    if (pickThread.isEmpty() && localSessions.isNotEmpty()) {
                        pickThread = threadUuidFromSessionId(localSessions.first().str("id")) ?: ""
                    }
                    Spacer(Modifier.height(10.dp))
                    if (localSessions.isNotEmpty()) {
                        Surface(
                            shape = CardShape,
                            color = CardWhite,
                            border = SoftBorder,
                            modifier = Modifier.fillMaxWidth().softCardShadow(1.dp),
                        ) {
                            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                localSessions.take(20).forEachIndexed { idx, s ->
                                    val sid = s.str("id")
                                    val st = threadUuidFromSessionId(sid) ?: return@forEachIndexed
                                    val sel = pickThread == st
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { pickThread = st }
                                            .background(if (sel) SelectedRowBg else Color.Transparent)
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(selected = sel, onClick = { pickThread = st })
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            s.str("title").ifEmpty { "未命名会话" },
                                            fontSize = 13.5.sp,
                                            color = TextMain,
                                            fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (idx < minOf(localSessions.size, 20) - 1) {
                                        HorizontalDivider(thickness = 0.5.dp, color = DividerSoft)
                                    }
                                }
                            }
                        }
                    } else {
                        Surface(
                            shape = CardShape,
                            color = CardWhite,
                            border = SoftBorder,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            EmptyStateView(
                                glyph = "⇄",
                                title = "未找到可切号的本地会话",
                                subtitle = "请先在具体会话内打开切号功能。",
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    val canSwitch = pickThread.isNotEmpty() && (dev?.accountBridge != false)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (canSwitch) BrandButtonGradient else Brush.linearGradient(listOf(DisabledSurface, DisabledSurface)))
                            .clickable(enabled = canSwitch) { switchDialogOpen = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "打开「${title.ifEmpty { "会话" }}」账号切换",
                            fontSize = 14.5.sp,
                            color = if (canSwitch) Color.White else DisabledContent,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (dev != null && !dev.accountBridge) {
                        Spacer(Modifier.height(8.dp))
                        Text("该电脑 Cockpit 版本未内置切号功能，请升级到 v1.6.11 及以上。", color = WarnAmber, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }

            if (currentTab == 1) {
                PullToRefreshBox(
                    isRefreshing = loadingOv,
                    onRefresh = { scope.launch { loadOverview() } },
                    modifier = Modifier.fillMaxSize(),
                ) {
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val canChat = pickThread.isNotEmpty()
                            UsagePill("当前会话", scopeMode == "chat" && canChat, enabled = canChat) { if (canChat) scopeMode = "chat" }
                            UsagePill("全部服务", scopeMode == "service") { scopeMode = "service" }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            UsagePill("今日", period == "today") { period = "today" }
                            UsagePill("近 7 天", period == "week") { period = "week" }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        shape = CardShape,
                        color = CardWhite,
                        border = SoftBorder,
                        modifier = Modifier.fillMaxWidth().softCardShadow(2.dp),
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth().background(BrandSoftGradient).padding(15.dp),
                        ) {
                            Column {
                                Text("当前后续账号", fontSize = 11.5.sp, color = TextMuted)
                                Text(selectedSummary, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.padding(top = 4.dp))
                                if (sessionInfo.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(sessionInfo, fontSize = 12.sp, color = TextMuted)
                                }
                                if (incomplete) {
                                    Spacer(Modifier.height(6.dp))
                                    StatusPill("部分数据仍在汇总中", StatusAmberBadgeBg, StatusAmberText)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    if (loadingOv && metrics.isEmpty()) {
                        UsageSkeletonGrid()
                        Spacer(Modifier.height(10.dp))
                    } else if (loadingOv) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp).clip(PillShape))
                        Spacer(Modifier.height(10.dp))
                    }
                    if (ovUnavailable.isNotEmpty()) {
                        Surface(
                            shape = InnerCardShape,
                            color = StatusAmberBg,
                            border = BorderStroke(1.dp, StatusAmberBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(ovUnavailable, fontSize = 13.sp, color = StatusAmberStrongText, modifier = Modifier.padding(14.dp))
                        }
                    }
                    metrics.chunked(2).forEach { pair ->
                        Row(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (m in pair) {
                                Surface(
                                    shape = InnerCardShape,
                                    color = CardWhite,
                                    border = SoftBorder,
                                    modifier = Modifier.weight(1f).softCardShadow(1.dp),
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(3.dp)
                                                .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                                                .background(BrandGradient),
                                        )
                                        Column(modifier = Modifier.padding(12.dp)) {
                                            Text(m.title, fontSize = 11.5.sp, color = TextMuted)
                                            Spacer(Modifier.height(6.dp))
                                            Text(m.value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextMain, maxLines = 1)
                                            if (m.progress != null) {
                                                val animProgress by animateFloatAsState(
                                                    targetValue = m.progress.coerceIn(0.02f, 1f),
                                                    animationSpec = tween(550),
                                                    label = "metric-bar",
                                                )
                                                Spacer(Modifier.height(7.dp))
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(5.dp)
                                                        .clip(PillShape)
                                                        .background(SurfaceSubtle),
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth(animProgress)
                                                            .height(5.dp)
                                                            .clip(PillShape)
                                                            .background(m.barColor),
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            Text(m.sub, fontSize = 11.sp, color = TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }

                    breakdown?.let { bd ->
                        TokenBreakdownCard(bd)
                    }

                    reqHealth?.let { (okCnt, failCnt) ->
                        Spacer(Modifier.height(10.dp))
                        RequestHealthCard(okCnt, failCnt)
                    }

                    if (error.isNotEmpty()) Text(error, color = DangerRed, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                    Spacer(Modifier.height(20.dp))
                }
                }
            }

            if (currentTab == 2) {
                PullToRefreshBox(
                    isRefreshing = loadingLogs && logsRows.isEmpty(),
                    onRefresh = { scope.launch { loadLogs(false) } },
                    modifier = Modifier.fillMaxSize(),
                ) {
                Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        UsagePill("当前会话", scopeMode == "chat" && pickThread.isNotEmpty(), enabled = pickThread.isNotEmpty()) {
                            if (pickThread.isNotEmpty()) scopeMode = "chat"
                        }
                        UsagePill("全部服务", scopeMode == "service") { scopeMode = "service" }
                        Spacer(Modifier.weight(1f))
                        UsagePill("今日", period == "today") { period = "today" }
                        UsagePill("近 7 天", period == "week") { period = "week" }
                    }
                    val okCount = remember(logsRows) { logsRows.count { it.ok } }
                    val failCount = remember(logsRows) { logsRows.count { !it.ok } }
                    val shownLogs = remember(logsRows, logFilter) {
                        when (logFilter) {
                            "ok" -> logsRows.filter { it.ok }
                            "fail" -> logsRows.filter { !it.ok }
                            else -> logsRows
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        UsagePill("全部 ${logsRows.size}", logFilter == "all") { logFilter = "all" }
                        UsagePill("成功 $okCount", logFilter == "ok") { logFilter = "ok" }
                        UsagePill("失败 $failCount", logFilter == "fail") { logFilter = "fail" }
                    }
                    if (error.isNotEmpty()) Text(error, color = DangerRed, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 8.dp),
                    ) {
                        if (!loadingLogs && shownLogs.isEmpty() && error.isEmpty()) {
                            item {
                                Surface(shape = CardShape, color = CardWhite, border = SoftBorder, modifier = Modifier.fillMaxWidth()) {
                                    EmptyStateView(
                                        glyph = "≡",
                                        title = if (logsRows.isEmpty()) "暂无请求记录" else "当前筛选下无记录",
                                        subtitle = if (logsRows.isEmpty()) "当前时间范围内还没有通过本地号池的请求" else "可切回「全部」查看其余请求",
                                        actionLabel = if (logsRows.isEmpty()) "刷新试试" else "显示全部",
                                        onAction = {
                                            if (logsRows.isEmpty()) scope.launch { loadLogs(false) } else logFilter = "all"
                                        },
                                    )
                                }
                            }
                        }
                        items(count = shownLogs.size, key = { shownLogs[it].id }) { idx ->
                            val r = shownLogs[idx]
                            val isExp = expandedLogId == r.id
                            Surface(
                                shape = InnerCardShape,
                                color = CardWhite,
                                border = SoftBorder,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .softCardShadow(1.dp)
                                    .clip(InnerCardShape)
                                    .animateContentSize()
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        expandedLogId = if (isExp) null else r.id
                                    },
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(r.timeText, fontSize = 12.sp, color = TextMain, fontWeight = FontWeight.SemiBold)
                                        Spacer(Modifier.width(8.dp))
                                        StatusPill(
                                            r.statusText,
                                            if (r.ok) StatusGreenBg else StatusRedBadgeBg,
                                            if (r.ok) StatusGreenText else StatusRedText,
                                        )
                                        Spacer(Modifier.weight(1f))
                                        Text(r.accountName, fontSize = 11.5.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        StatusPill(r.model.ifEmpty { "—" }, StatusSlateBg, TextMain, fontSize = 10.5.sp)
                                        Text(r.latencyText, fontSize = 11.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(r.tokenText, fontSize = 11.sp, color = TextMuted, modifier = Modifier.padding(top = 5.dp))
                                    if (r.error.isNotEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = StatusRedBg,
                                            border = BorderStroke(1.dp, StatusRedBorder),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(
                                                r.error,
                                                fontSize = 11.5.sp,
                                                color = StatusRedText,
                                                maxLines = if (isExp) Int.MAX_VALUE else 3,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                    if (isExp) {
                                        Spacer(Modifier.height(8.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text("点击可收起", fontSize = 10.5.sp, color = TextMuted, modifier = Modifier.weight(1f))
                                            Surface(
                                                shape = PillShape,
                                                color = StatusBlueBg,
                                                border = BorderStroke(1.dp, StatusBlueBorder),
                                                modifier = Modifier.clip(PillShape).clickable {
                                                    val detail = buildString {
                                                        append("${r.timeText} · ${r.statusText}\n")
                                                        append("账号：${r.accountName} · 模型：${r.model}\n")
                                                        append("${r.latencyText}\n${r.tokenText}")
                                                        if (r.error.isNotEmpty()) append("\n错误：${r.error}")
                                                    }
                                                    clipboard.setText(AnnotatedString(detail))
                                                    android.widget.Toast.makeText(context, "已复制请求详情", android.widget.Toast.LENGTH_SHORT).show()
                                                },
                                            ) {
                                                Text("复制详情", fontSize = 10.5.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        item {
                            if (logsCursor != null) {
                                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                    OutlinedButton(onClick = { scope.launch { loadLogs(true) } }, enabled = !loadingLogs) {
                                        Text(if (loadingLogs) "加载中…" else "加载更多", color = PrimaryBlue)
                                    }
                                }
                            } else if (!loadingLogs && logsRows.isNotEmpty()) {
                                Text(
                                    "没有更多记录了",
                                    fontSize = 12.sp,
                                    color = TextMuted,
                                    modifier = Modifier.fillMaxWidth().wrapContentSize(Alignment.Center).padding(vertical = 8.dp),
                                )
                            } else if (loadingLogs) {
                                SessionListSkeleton(count = 4)
                            }
                        }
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

@Composable
private fun TokenBreakdownCard(bd: TokenBreakdown) {
    val total = (bd.cached + bd.freshInput + bd.output).coerceAtLeast(1L).toFloat()
    val cachedColor = Color(0xFF4F46E5)
    val freshColor = Color(0xFF2563EB)
    val outColor = Color(0xFF10B981)
    Surface(
        shape = InnerCardShape,
        color = CardWhite,
        border = SoftBorder,
        modifier = Modifier.fillMaxWidth().softCardShadow(1.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Token 构成分布", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                Spacer(Modifier.weight(1f))
                Text("共 ${fmtTokens(bd.cached + bd.freshInput + bd.output)}", fontSize = 11.5.sp, color = TextMuted)
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(PillShape)
                    .background(SurfaceSubtle),
            ) {
                if (bd.cached > 0) Box(Modifier.weight(bd.cached / total).fillMaxHeight().background(cachedColor))
                if (bd.freshInput > 0) Box(Modifier.weight(bd.freshInput / total).fillMaxHeight().background(freshColor))
                if (bd.output > 0) Box(Modifier.weight(bd.output / total).fillMaxHeight().background(outColor))
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                LegendItem("缓存输入", fmtTokens(bd.cached), cachedColor)
                LegendItem("新增输入", fmtTokens(bd.freshInput), freshColor)
                LegendItem("模型输出", fmtTokens(bd.output), outColor)
            }
        }
    }
}

@Composable
private fun LegendItem(label: String, value: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(5.dp))
        Column {
            Text(label, fontSize = 10.5.sp, color = TextMuted)
            Text(value, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        }
    }
}

@Composable
private fun UsagePill(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Surface(
        shape = PillShape,
        color = if (selected) StatusBlueBg else SurfaceSubtle,
        border = if (selected) BorderStroke(1.dp, StatusBlueBorder) else null,
        modifier = Modifier.clickable(enabled = enabled) { onClick() },
    ) {
        Text(
            label,
            fontSize = 11.5.sp,
            color = when {
                !enabled -> DisabledContent
                selected -> PrimaryBlue
                else -> TextMuted
            },
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun RequestHealthCard(okCount: Long, failCount: Long) {
    val total = (okCount + failCount).coerceAtLeast(1L)
    val okFrac by animateFloatAsState(
        targetValue = (okCount.toFloat() / total.toFloat()).coerceIn(0f, 1f),
        animationSpec = tween(550),
        label = "req-health-ok",
    )
    Surface(
        shape = InnerCardShape,
        color = CardWhite,
        border = SoftBorder,
        modifier = Modifier.fillMaxWidth().softCardShadow(1.dp),
    ) {
        Column(modifier = Modifier.padding(13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("请求成功率分布", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.weight(1f))
                Text("${fmtCount(total)} 次", fontSize = 11.sp, color = TextMuted)
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().height(10.dp).clip(PillShape).background(if (failCount > 0L) DangerRed.copy(alpha = 0.78f) else SurfaceSubtle),
            ) {
                if (okFrac > 0f) {
                    Box(modifier = Modifier.fillMaxWidth(okFrac).fillMaxHeight().background(SuccessGreen))
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(SuccessGreen, CircleShape))
                    Spacer(Modifier.width(5.dp))
                    Text("成功 ${fmtCount(okCount)}", fontSize = 11.5.sp, color = TextMain)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(DangerRed, CircleShape))
                    Spacer(Modifier.width(5.dp))
                    Text("失败 ${fmtCount(failCount)}", fontSize = 11.5.sp, color = TextMain)
                }
            }
        }
    }
}
