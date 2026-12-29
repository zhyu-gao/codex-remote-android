package com.codex.remote.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.codex.remote.net.RemoteBridge
import com.codex.remote.protocol.*
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

private data class SwitchRowUi(
    val reference: String,
    val label: String,
    val planText: String,
    val quotaText: String,
    val fiveHourPct: Long?,
    val weeklyPct: Long?,
    val isCurrent: Boolean,
    val disabled: Boolean,
    val badges: List<Pair<String, String>>, // text -> style key
)

private fun buildSwitchRows(accounts: JsonObject?): List<SwitchRowUi> {
    val choice = accounts?.obj("accountChoice")
    val selected = choice?.obj("selected")
    val out = ArrayList<SwitchRowUi>()
    out.add(
        SwitchRowUi(
            reference = "auto",
            label = "自动选择",
            planText = "",
            quotaText = "由 Cockpit 号池自动分配可用账号",
            fiveHourPct = null,
            weeklyPct = null,
            isCurrent = selected == null,
            disabled = false,
            badges = if (selected == null) listOf("当前选择" to "ok") else emptyList(),
        ),
    )
    val items = accounts?.obj("members")?.arr("items") ?: JsonArray(emptyList())
    for (el in items) {
        val item = el as? JsonObject ?: continue
        val ref = item.strOrNull("reference") ?: continue
        val isCur = selected != null && selected.strOrNull("reference") == ref
        val fiveH = item.long("fiveHour")
        val weekly = item.long("weekly")
        val qbits = ArrayList<String>()
        fiveH?.let { qbits.add("5h 剩 $it%") }
        weekly?.let { qbits.add("周 剩 $it%") }
        item.strOrNull("credits")?.let { if (it.isNotEmpty()) qbits.add("余额 $it") }
        if (qbits.isEmpty()) qbits.add(if (item.str("plan") == "API_KEY") "按量计费" else "额度 —")
        val badges = ArrayList<Pair<String, String>>()
        if (isCur) badges.add("当前选择" to "ok")
        if (item.bool("paused") == true) badges.add("已暂停" to "warn")
        if (item.bool("unavailable") == true) badges.add("需重新登录" to "err")
        if (item.bool("stale") == true && item.bool("unavailable") != true) badges.add("额度未刷新" to "")
        val plan = item.str("plan")
        out.add(
            SwitchRowUi(
                reference = ref,
                label = item.str("name").ifEmpty { "未命名账号" },
                planText = if (plan == "API_KEY") "API" else plan,
                quotaText = qbits.joinToString(" · "),
                fiveHourPct = fiveH,
                weeklyPct = weekly,
                isCurrent = isCur,
                disabled = item.bool("unavailable") == true || item.bool("paused") == true,
                badges = badges,
            ),
        )
    }
    return out
}

@Composable
private fun QuotaBar(label: String, pct: Long, modifier: Modifier = Modifier) {
    val clamped = (pct.toFloat() / 100f).coerceIn(0f, 1f)
    val animFill by animateFloatAsState(
        targetValue = if (clamped > 0f) clamped.coerceAtLeast(0.03f) else 0f,
        animationSpec = tween(520),
        label = "quota-bar",
    )
    val barColor = when {
        pct >= 50 -> SuccessGreen
        pct >= 20 -> WarnAmber
        else -> DangerRed
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        Text(label, fontSize = 10.sp, color = TextMuted, modifier = Modifier.width(20.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(5.dp)
                .clip(PillShape)
                .background(SurfaceSubtle),
        ) {
            if (animFill > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animFill)
                        .height(5.dp)
                        .clip(PillShape)
                        .background(barColor),
                )
            }
        }
        Spacer(Modifier.width(5.dp))
        Text("$pct%", fontSize = 10.sp, color = barColor, fontWeight = FontWeight.Medium, modifier = Modifier.width(30.dp), textAlign = TextAlign.End)
    }
}

@Composable
fun SwitchAccountDialog(
    bridge: RemoteBridge,
    deviceId: String,
    threadId: String,
    sessionTitle: String,
    initialDriver: String = "codex",
    onDismiss: () -> Unit,
    onSwitched: (label: String) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var driver by remember { mutableStateOf(initialDriver.ifEmpty { "codex" }) }
    var loading by remember { mutableStateOf(false) }
    var switchingRef by remember { mutableStateOf<String?>(null) }
    var rows by remember { mutableStateOf<List<SwitchRowUi>>(emptyList()) }
    var notice by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    var unavailableHint by remember { mutableStateOf("") }
    var confirmTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun loadAccounts() {
        scope.launch {
            loading = true
            notice = ""
            try {
                val res = bridge.accountBridge(
                    deviceId, "overview",
                    params = buildJsonObject {
                        put("onlyAccounts", true)
                        put("threadId", threadId)
                        put("driver", driver)
                        put("page", 0)
                    },
                    timeoutMs = 35_000,
                )
                val acc = res.obj("accounts")
                rows = buildSwitchRows(acc)
                val reason = acc?.str("unavailableReason") ?: ""
                unavailableHint = if (acc?.bool("available") == false) {
                    when (reason) {
                        "binding_changed" -> "当前会话未走 Cockpit 本地号池（电脑端可能在用自定义供应商），不支持在此切号。"
                        "service_unavailable" -> "本地号池服务暂不可用或未走本地号池路由。"
                        "choice_unavailable" -> "当前会话暂不支持切换该账号。"
                        else -> "账号列表暂不可用"
                    }
                } else ""
            } catch (e: Exception) {
                error = true
                notice = e.message ?: "加载失败"
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(driver, threadId) { loadAccounts() }

    fun doSwitch(target: String, label: String) {
        scope.launch {
            switchingRef = target
            notice = "正在切换至「$label」…"
            error = false
            try {
                val fresh = bridge.accountBridge(
                    deviceId, "overview",
                    params = buildJsonObject {
                        put("onlyAccounts", true); put("threadId", threadId); put("driver", driver); put("page", 0)
                    },
                )
                val revision = fresh.obj("accounts")?.obj("accountChoice")?.long("revision")
                val res = bridge.accountBridge(
                    deviceId, "switch",
                    params = buildJsonObject {
                        put("threadId", threadId)
                        put("driver", driver)
                        put("target", target)
                        if (revision != null) put("revision", revision) else put("revision", JsonNull)
                        put("period", "week")
                        put("scope", "chat")
                    },
                    timeoutMs = 60_000,
                )
                if (res.bool("switched") == true) {
                    val msg = if (target == "auto") "已设为自动选择，下一条消息起生效" else "已切换至「$label」，下一条消息起生效"
                    notice = msg
                    error = false
                    rows = buildSwitchRows(res.obj("accounts") ?: fresh.obj("accounts"))
                    onSwitched(if (target == "auto") "自动选择" else label)
                } else if (res.strOrNull("reason") == "choice_changed") {
                    notice = "选择已被其他窗口修改，已同步最新状态，请再次确认"
                    rows = buildSwitchRows(fresh.obj("accounts"))
                    error = false
                } else {
                    notice = res.strOrNull("error") ?: "切换未生效，请重试"
                    error = true
                }
            } catch (e: Exception) {
                notice = e.message ?: "切换失败"
                error = true
            } finally {
                switchingRef = null
            }
        }
    }

    Dialog(onDismissRequest = { if (switchingRef == null) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = CardWhite,
            border = SoftBorder,
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.85f),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(3.5.dp).height(18.dp).clip(PillShape).background(BrandGradient))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "切换账号 · ${sessionTitle.ifEmpty { "当前会话" }}",
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextMain,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss, enabled = switchingRef == null) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭", tint = TextMuted)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    for ((key, label) in com.codex.remote.ui.DRIVER_NAMES) {
                        val active = driver == key
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) StatusBlueBg else SurfaceElevated,
                            border = BorderStroke(1.dp, if (active) PrimaryBlue else BorderLight),
                            modifier = Modifier.weight(1f).clickable(enabled = switchingRef == null && driver != key) { driver = key },
                        ) {
                            Text(
                                label,
                                fontSize = 11.5.sp,
                                textAlign = TextAlign.Center,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                                color = if (active) PrimaryBlue else TextMuted,
                                maxLines = 1,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (loading && rows.isEmpty()) {
                    SessionListSkeleton(count = 3, modifier = Modifier.padding(vertical = 4.dp))
                } else if (loading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp).clip(PillShape))
                    Spacer(Modifier.height(6.dp))
                }
                if (unavailableHint.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = StatusAmberBg,
                        border = BorderStroke(1.dp, StatusAmberBorder),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    ) {
                        Text(unavailableHint, color = StatusAmberStrongText, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                    }
                }
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(rows, key = { it.reference }) { row ->
                        val bg = if (row.isCurrent) SelectedRowBg else SurfaceElevated
                        val borderColor = if (row.isCurrent) PrimaryBlue else BorderLight
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(bg, RoundedCornerShape(13.dp))
                                .border(1.dp, borderColor, RoundedCornerShape(13.dp))
                                .clickable(enabled = !row.disabled && switchingRef == null) {
                                    confirmTarget = row.reference to row.label
                                }
                                .padding(12.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    row.label,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (row.disabled) TextMuted else TextMain,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (row.planText.isNotEmpty()) {
                                    StatusPill(row.planText, StatusSlateBg, TextMuted, fontSize = 10.sp)
                                    Spacer(Modifier.width(4.dp))
                                }
                                if (switchingRef == row.reference) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = PrimaryBlue)
                                } else if (row.isCurrent) {
                                    Icon(Icons.Filled.Check, contentDescription = "当前", tint = PrimaryBlue, modifier = Modifier.size(20.dp))
                                }
                            }
                            if (row.fiveHourPct != null || row.weeklyPct != null) {
                                Spacer(Modifier.height(7.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    row.fiveHourPct?.let { QuotaBar("5h", it) }
                                    row.weeklyPct?.let { QuotaBar("周", it) }
                                }
                            } else {
                                Spacer(Modifier.height(4.dp))
                                Text(row.quotaText, fontSize = 12.sp, color = TextMuted)
                            }
                            if (row.badges.isNotEmpty()) {
                                Spacer(Modifier.height(7.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    for ((text, style) in row.badges) {
                                        val (fg, bgc) = when (style) {
                                            "ok" -> Pair(StatusGreenText, StatusGreenBg)
                                            "warn" -> Pair(StatusAmberText, StatusAmberBadgeBg)
                                            "err" -> Pair(StatusRedText, StatusRedBadgeBg)
                                            else -> Pair(TextMuted, StatusSlateBg)
                                        }
                                        StatusPill(text, bgc, fg, fontSize = 10.sp)
                                    }
                                }
                            }
                        }
                    }
                }
                if (notice.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(notice, fontSize = 12.5.sp, color = if (error) DangerRed else PrimaryBlue, modifier = Modifier.weight(1f))
                        if (error && !loading) {
                            TextButton(onClick = { loadAccounts() }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text("重试", fontSize = 12.sp, color = PrimaryBlue, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                Text(
                    "仅影响该会话后续请求，不修改电脑默认登录账号",
                    fontSize = 11.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }

    val target = confirmTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { confirmTarget = null },
            containerColor = CardWhite,
            title = { Text("切换本会话账号", color = TextMain, fontWeight = FontWeight.Bold) },
            text = { Text("将「${sessionTitle}」后续请求切换至「${target.second}」？\n\n仅影响该会话下一条消息，不修改默认登录账号。", color = TextMain) },
            confirmButton = {
                TextButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    confirmTarget = null
                    doSwitch(target.first, target.second)
                }) { Text("确认切换", color = PrimaryBlue, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { confirmTarget = null }) { Text("取消", color = TextMuted) } },
        )
    }
}
