package com.codex.remote.ui

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
import com.codex.remote.ui.components.SwitchAccountDialog
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

private data class PendingEntry(
    val sessionId: String,
    val title: String,
    val count: Int,
    val kind: String,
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
    val pendingMap by bridge.pendingPrompts.collectAsStateWithLifecycle()
    val prefs = remember { context.getSharedPreferences("codex_remote_prefs", Context.MODE_PRIVATE) }
    var username by remember { mutableStateOf("") }
    var confirmLogout by remember { mutableStateOf(false) }
    var quickSwitch by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var selectedId by remember { mutableStateOf(prefs.getString("selected_device_id", "").orEmpty()) }
    var refreshing by remember { mutableStateOf(false) }
    var onlyStars by remember { mutableStateOf(false) }
    var stars by remember { mutableStateOf(emptyMap<String, String>()) }
    var notifEnabled by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notifEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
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
                    PendingEntry(sid, titles[sid] ?: "未命名会话", ps.size, ps.firstOrNull()?.str("kind").orEmpty())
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
    }

    fun selectDevice(id: String) {
        selectedId = id
        prefs.edit().putString("selected_device_id", id).apply()
    }

    Scaffold(
        topBar = {
            Column(modifier = Modifier.background(HeaderSoftGradient)) {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BrandMark(size = 32.dp, rounded = 10.dp)
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("远程电脑", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain)
                                if (username.isNotEmpty()) Text(username, fontSize = 11.sp, color = TextMuted)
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
                            Text("检查更新", fontSize = 11.5.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        IconButton(onClick = { bridge.refresh() }) { Icon(Icons.Filled.Refresh, contentDescription = "刷新", tint = PrimaryBlue) }
                        IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, contentDescription = "设置", tint = PrimaryBlue) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
                HorizontalDivider(thickness = 1.dp, color = BorderLight)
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
                contentPadding = PaddingValues(vertical = 12.dp),
            ) {
            if (!notifEnabled) {
                item(key = "notif-banner") {
                    NotificationBanner(onEnable = onEnableNotifications)
                }
            }

            item(key = "channel-status") {
                val label = when {
                    connected -> "通道已连接"
                    reconnecting -> "连接中断，正在自动重连…"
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
                        Box(modifier = Modifier.size(8.dp).background(color, CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(label, fontSize = 12.sp, color = if (connected) StatusGreenText else StatusAmberText, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.weight(1f))
                        Text(
                            if (devices.isEmpty()) "无已绑定电脑" else "已绑定 ${devices.size} 台电脑",
                            fontSize = 11.5.sp, color = TextMuted,
                        )
                    }
                }
            }

            if (pendingItems.isNotEmpty()) {
                val pendingDeviceId = selected?.id.orEmpty()
                item(key = "pending-hub") {
                    PendingHubCard(
                        items = pendingItems,
                        onOpen = { sid, title ->
                            if (pendingDeviceId.isNotEmpty()) onOpenSession(pendingDeviceId, sid, title)
                        },
                    )
                }
            }

            val cur = selected
            if (cur != null) {
                item(key = "device-switcher") {
                    DeviceSwitcherCard(
                        devices = devices,
                        selected = cur,
                        pendingByDevice = pendingByDevice,
                        onSelect = { selectDevice(it) },
                        onOpenUsage = { onOpenUsage(cur.id, "", "服务用量") },
                        onSelectInstance = { iid ->
                            bridge.selectInstance(cur.id, iid)
                            settings.setInstance(cur.id, iid)
                        },
                    )
                }
                item(key = "device-content-${cur.id}-${cur.instanceId}") {
                    DeviceContentCard(
                        device = cur,
                        pendingMap = pendingMap,
                        stars = stars,
                        onlyStars = onlyStars,
                        onToggleOnlyStars = { onlyStars = !onlyStars },
                        onToggleStar = { sid, title ->
                            stars = settings.setStar(cur.id, sid, if (stars.containsKey(sid)) "" else title)
                        },
                        onOpenProject = { pid, pname -> onOpenProject(cur.id, pid, pname) },
                        onOpenSession = { sid, title -> onOpenSession(cur.id, sid, title) },
                        onQuickSwitch = { threadId, title -> quickSwitch = Triple(cur.id, threadId, title) },
                    )
                }
            } else if (connected) {
                item(key = "empty") {
                    Surface(
                        shape = RoundedCornerShape(16.dp), color = CardWhite,
                        border = BorderStroke(1.dp, Color(0xFFE8EDF5)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "当前账号还没有绑定在线电脑。\n请在电脑端远程控制里确认已绑定到当前账号。",
                            fontSize = 13.sp, color = TextMuted, modifier = Modifier.padding(20.dp),
                        )
                    }
                }
            }

            item(key = "footer") {
                val ver = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "" }
                if (ver.isNotEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text("Codex Remote v$ver", fontSize = 11.sp, color = TextMuted)
                    }
                }
            }
            }
        }
    }

    quickSwitch?.let { qs ->
        SwitchAccountDialog(
            bridge = bridge, deviceId = qs.first, threadId = qs.second, sessionTitle = qs.third,
            onDismiss = { quickSwitch = null },
        )
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出登录") },
            text = { Text("退出后将断开远程连接、停止后台任务监听并清除本机登录凭证，确定退出吗？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    scope.launch {
                        bridge.stop()
                        auth.logout()
                        onLogout()
                    }
                }) { Text("退出", color = DangerRed) }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun NotificationBanner(onEnable: () -> Unit) {
    Surface(
        color = Color(0xFFFFF7ED),
        shape = InnerCardShape,
        border = BorderStroke(1.dp, Color(0xFFFED7AA)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(30.dp).background(Color(0xFFFFEDD5), CircleShape), contentAlignment = Alignment.Center) {
                Text("!", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFFC2410C))
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("通知提醒未开启", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF9A3412))
                Spacer(Modifier.height(2.dp))
                Text("开启后，任务完成和需要审批时会弹窗提醒", fontSize = 11.5.sp, color = Color(0xFF7C2D12))
            }
            Surface(shape = PillShape, color = Color.White, border = BorderStroke(1.dp, Color(0xFFFED7AA)), modifier = Modifier.clickable { onEnable() }) {
                Text("去开启", fontSize = 12.sp, color = Color(0xFFC2410C), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
            }
        }
    }
}

@Composable
private fun PendingHubCard(
    items: List<PendingEntry>,
    onOpen: (sessionId: String, title: String) -> Unit,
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
                    Modifier.size(28.dp).background(Color(0xFFFEF3C7), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Text("!", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = StatusAmberText) }
                Spacer(Modifier.width(9.dp))
                Text("待你处理（$total）", fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF92400E))
                Spacer(Modifier.weight(1f))
                StatusPill("点击直达", Color(0xFFFEF3C7), StatusAmberText, fontSize = 10.5.sp)
            }
            Spacer(Modifier.height(6.dp))
            shown.forEachIndexed { i, entry ->
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .clickable { onOpen(entry.sessionId, entry.title) }
                        .background(Color.White.copy(alpha = 0.62f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        entry.title, fontSize = 13.sp, color = TextMain, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    StatusPill(
                        "${if (entry.kind == "questions") "待回答" else "待审批"} ${entry.count}",
                        Color(0xFFFEF3C7), StatusAmberText,
                    )
                }
                if (i < shown.lastIndex) Spacer(Modifier.height(5.dp))
            }
            if (items.size > shown.size) {
                Text("另有 ${items.size - shown.size} 个会话待处理", fontSize = 11.sp, color = StatusAmberText, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

@Composable
private fun DeviceSwitcherCard(
    devices: List<DeviceInfo>,
    selected: DeviceInfo,
    pendingByDevice: Map<String, Int>,
    onSelect: (String) -> Unit,
    onOpenUsage: () -> Unit,
    onSelectInstance: (String) -> Unit,
) {
    Surface(
        shape = CardShape, color = CardWhite,
        border = SoftBorder,
        modifier = Modifier.fillMaxWidth().softCardShadow(3.dp),
    ) {
        Column {
            Box(
                modifier = Modifier.fillMaxWidth().background(
                    if (selected.online) HeroGradient
                    else Brush.linearGradient(listOf(Color(0xFF64748B), Color(0xFF475569))),
                ).padding(horizontal = 15.dp, vertical = 14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(42.dp).clip(RoundedCornerShape(13.dp))
                            .background(Color.White.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("›_", fontSize = 20.sp, color = Color(0xFF93C5FD), fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            selected.name, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(5.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(7.dp).background(
                                    if (selected.online) Color(0xFF6EE7B7) else Color(0xFFCBD5E1), CircleShape,
                                ),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                if (selected.online) "在线" else "离线",
                                fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.92f),
                            )
                            Spacer(Modifier.width(7.dp))
                            Surface(shape = RoundedCornerShape(6.dp), color = Color.White.copy(alpha = 0.18f)) {
                                Text(
                                    if (selected.kind == "cockpit") "Cockpit" else "Agent",
                                    fontSize = 10.sp, color = Color.White,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                    if (selected.online && selected.accountBridge) {
                        Surface(
                            shape = PillShape, color = Color.White.copy(alpha = 0.18f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                            modifier = Modifier.clickable { onOpenUsage() },
                        ) {
                            Text(
                                "用量", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                            )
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
                                    color = if (sel) PrimaryBlue else Color(0xFFF1F5F9),
                                    border = if (sel) null else BorderStroke(1.dp, BorderLight),
                                    modifier = Modifier.clickable { onSelect(d.id) },
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    ) {
                                        Box(
                                            Modifier.size(6.dp).background(
                                                if (d.online) (if (sel) Color.White else SuccessGreen) else Color(0xFF94A3B8),
                                                CircleShape,
                                            ),
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            d.name, fontSize = 12.sp,
                                            color = if (sel) Color.White else TextMain,
                                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 130.dp),
                                        )
                                        val badge = pendingByDevice[d.id] ?: 0
                                        if (badge > 0) {
                                            Spacer(Modifier.width(5.dp))
                                            Surface(shape = PillShape, color = Color(0xFFFEF3C7)) {
                                                Text(
                                                    "$badge", fontSize = 10.sp, color = StatusAmberText,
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
private fun DeviceContentCard(
    device: DeviceInfo,
    pendingMap: Map<String, List<JsonObject>>,
    stars: Map<String, String>,
    onlyStars: Boolean,
    onToggleOnlyStars: () -> Unit,
    onToggleStar: (String, String) -> Unit,
    onOpenProject: (String, String) -> Unit,
    onOpenSession: (String, String) -> Unit,
    onQuickSwitch: (threadId: String, title: String) -> Unit,
) {
    var tab by remember(device.id) { mutableIntStateOf(0) }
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
        shape = CardShape, color = CardWhite,
        border = SoftBorder,
        modifier = Modifier.fillMaxWidth().softCardShadow(2.dp),
    ) {
        Column(modifier = Modifier.padding(13.dp)) {
            if (!device.online) {
                Text("电脑离线，连接后可查看项目与会话", fontSize = 13.sp, color = TextMuted, modifier = Modifier.padding(vertical = 6.dp))
                return@Column
            }

            Row(
                modifier = Modifier.fillMaxWidth().background(Color(0xFFF1F5F9), RoundedCornerShape(12.dp)).padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val tabs = listOf("最近会话（${device.recent.size}）", "项目（${device.projects.size}）")
                for ((i, title) in tabs.withIndex()) {
                    val sel = tab == i
                    Box(
                        modifier = Modifier.weight(1f)
                            .then(if (sel) Modifier.shadow(2.dp, RoundedCornerShape(10.dp), ambientColor = SoftShadowColor, spotColor = SoftSpotColor) else Modifier)
                            .background(if (sel) Color.White else Color.Transparent, RoundedCornerShape(10.dp))
                            .clickable { tab = i }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            title, fontSize = 12.sp,
                            color = if (sel) PrimaryBlue else TextMuted,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = PillShape,
                    color = if (onlyStars) StatusAmberBg else StatusSlateBg,
                    border = if (onlyStars) BorderStroke(1.dp, StatusAmberBorder) else null,
                    modifier = Modifier.clickable { onToggleOnlyStars() },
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

            if (tab == 0) {
                val visibleRecent = if (onlyStars) device.recent.filter { stars.containsKey(it.str("id")) } else device.recent
                if (visibleRecent.isEmpty()) {
                    Text(
                        if (onlyStars) "暂无收藏的会话" else "暂无最近会话（或正在同步…）",
                        fontSize = 13.sp, color = TextMuted, modifier = Modifier.padding(vertical = 14.dp, horizontal = 4.dp),
                    )
                }
                val recentSorted = remember(visibleRecent, pendingMap) {
                    visibleRecent.sortedWith(
                        compareByDescending<JsonObject> { stars.containsKey(it.str("id")) }
                            .thenByDescending { pendingMap[RemoteBridge.promptKey(device.id, it.str("id"))].orEmpty().size }
                            .thenByDescending { it.bool("running") == true }
                            .thenByDescending { it.long("updatedAt") ?: 0L }
                    )
                }
                for (s in recentSorted.take(20)) {
                    val sid = s.str("id")
                    val title = s.str("title").ifEmpty { "未命名会话" }
                    val projName = sessionProjectNames[sid].orEmpty()
                    val pendingCount = pendingMap[RemoteBridge.promptKey(device.id, sid)].orEmpty().size
                    val timeText = fmtDateTime(s.long("updatedAt"))
                    val subText = (if (projName.isNotBlank()) "$projName · " else "") + timeText
                    val tid = threadUuidFromSessionId(sid)
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { onOpenSession(sid, title) }.padding(vertical = 9.dp, horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(
                                    if (pendingCount > 0) StatusAmberBg else if (s.bool("running") == true) StatusGreenBg else StatusBlueBg,
                                ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    title.take(1).uppercase(), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                    color = if (pendingCount > 0) StatusAmberText else if (s.bool("running") == true) StatusGreenText else PrimaryBlue,
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(title, fontSize = 14.sp, color = TextMain, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(3.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(subText, fontSize = 11.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    if (pendingCount > 0) {
                                        Spacer(Modifier.width(6.dp))
                                        StatusPill("待审批 $pendingCount", Color(0xFFFEF3C7), StatusAmberText)
                                    } else if (s.bool("running") == true) {
                                        Spacer(Modifier.width(6.dp))
                                        StatusPill("进行中", StatusGreenBg, StatusGreenText)
                                    }
                                }
                            }
                            val starred = stars.containsKey(sid)
                            Box(
                                modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp))
                                    .clickable { onToggleStar(sid, title) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (starred) "★" else "☆", fontSize = 16.sp,
                                    color = if (starred) StatusAmberText else Color(0xFFCBD5E1),
                                )
                            }
                            if (tid != null && device.accountBridge) {
                                Surface(shape = PillShape, color = StatusBlueBg, modifier = Modifier.clickable { onQuickSwitch(tid, title) }) {
                                    Text("切号", fontSize = 11.5.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                                }
                            } else {
                                Text("›", fontSize = 18.sp, color = Color(0xFFCBD5E1), modifier = Modifier.padding(start = 2.dp))
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = Color(0xFFF0F3F8))
                    }
                }
            } else {
                if (device.projects.isEmpty()) {
                    Text("暂无项目（或正在同步…）", fontSize = 13.sp, color = TextMuted, modifier = Modifier.padding(vertical = 14.dp, horizontal = 4.dp))
                }
                for (p in device.projects) {
                    val pid = p.str("id")
                    val pname = p.str("name").ifEmpty { "未分组项目" }
                    val sessList = p.arr("sessions") ?: emptyList()
                    val runningCount = sessList.count { (it as? JsonObject)?.bool("running") == true }
                    val projPending = sessList.sumOf { el ->
                        (el as? JsonObject)?.let { pendingMap[RemoteBridge.promptKey(device.id, it.str("id"))].orEmpty().size } ?: 0
                    }
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { onOpenProject(pid, pname) }.padding(vertical = 10.dp, horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(StatusBlueBg),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Home, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(18.dp)) }
                            Spacer(Modifier.width(10.dp))
                            Text(pname, fontSize = 14.sp, color = TextMain, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (projPending > 0) {
                                StatusPill("待审批 $projPending", Color(0xFFFEF3C7), StatusAmberText)
                                Spacer(Modifier.width(6.dp))
                            }
                            if (runningCount > 0) {
                                StatusPill("${runningCount} 进行中", StatusGreenBg, StatusGreenText)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text("${sessList.size}", fontSize = 12.sp, color = TextMuted)
                            Text("  ›", fontSize = 16.sp, color = Color(0xFFCBD5E1))
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = Color(0xFFF0F3F8))
                    }
                }
            }
        }
    }
}
