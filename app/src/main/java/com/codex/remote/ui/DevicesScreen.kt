package com.codex.remote.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.codex.remote.ui.components.SwitchAccountDialog
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.*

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
) {
    val scope = rememberCoroutineScope()
    val devices by bridge.devices.collectAsStateWithLifecycle()
    val connected by bridge.connected.collectAsStateWithLifecycle()
    var username by remember { mutableStateOf("") }
    var confirmLogout by remember { mutableStateOf(false) }
    var quickSwitch by remember { mutableStateOf<Triple<String, String, String>?>(null) }

    LaunchedEffect(Unit) {
        bridge.start()
        bridge.refresh()
        username = auth.me()?.strOrNull("username") ?: ""
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text("远程电脑", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                            if (username.isNotEmpty()) Text(username, fontSize = 11.sp, color = TextMuted)
                        }
                    },
                    actions = {
                        TextButton(onClick = onCheckUpdate, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                            Text("更新", fontSize = 13.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium)
                        }
                        IconButton(onClick = { bridge.refresh() }) { Icon(Icons.Filled.Refresh, contentDescription = "刷新", tint = PrimaryBlue) }
                        IconButton(onClick = { confirmLogout = true }) { Icon(Icons.Filled.ExitToApp, contentDescription = "退出", tint = TextMuted) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = CardWhite),
                )
                HorizontalDivider(thickness = 1.dp, color = BorderLight)
            }
        },
        containerColor = BgLight,
    ) { inner ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(inner).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            item {
                val label = if (connected) "通道已连接" else "正在连接远程控制通道…"
                val color = if (connected) SuccessGreen else WarnAmber
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                    Box(modifier = Modifier.size(8.dp).background(color, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(label, fontSize = 12.5.sp, color = TextMuted)
                    Spacer(Modifier.weight(1f))
                    if (devices.isEmpty()) {
                        Text("无已绑定电脑", fontSize = 12.sp, color = TextMuted)
                    }
                }
            }

            items(count = devices.size, key = { idx -> devices[idx].id }) { idx ->
                val d = devices[idx]
                DeviceCard(
                    device = d,
                    onOpenProject = { pid, pname -> onOpenProject(d.id, pid, pname) },
                    onOpenSession = { sid, title -> onOpenSession(d.id, sid, title) },
                    onOpenUsage = { onOpenUsage(d.id, "", "服务用量") },
                    onQuickSwitch = { threadId, title -> quickSwitch = Triple(d.id, threadId, title) },
                )
            }

            if (devices.isEmpty() && connected) {
                item {
                    Surface(shape = RoundedCornerShape(14.dp), color = CardWhite, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "当前账号还没有绑定在线电脑。\n请在电脑端远程控制里确认已绑定到当前账号。",
                            fontSize = 13.sp, color = TextMuted, modifier = Modifier.padding(20.dp),
                        )
                    }
                }
            }

            item {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val ver = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }
                if (ver.isNotEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text("Codex Remote v$ver", fontSize = 11.sp, color = TextMuted)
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
            text = { Text("退出后将断开远程连接并清除本机登录凭证，确定退出吗？") },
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
private fun DeviceCard(
    device: DeviceInfo,
    onOpenProject: (String, String) -> Unit,
    onOpenSession: (String, String) -> Unit,
    onOpenUsage: () -> Unit,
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
        shape = RoundedCornerShape(18.dp), color = CardWhite,
        border = BorderStroke(1.dp, Color(0xFFE8EDF5)),
        shadowElevation = 1.dp, modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(9.dp).background(if (device.online) SuccessGreen else Color(0xFF94A3B8), CircleShape),
                )
                Spacer(Modifier.width(8.dp))
                Text(device.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (device.kind == "cockpit") Color(0xFFE0EDFF) else Color(0xFFF1F5F9),
                ) {
                    Text(
                        if (device.kind == "cockpit") "Cockpit" else "Agent",
                        fontSize = 11.sp, color = if (device.kind == "cockpit") PrimaryBlue else TextMuted,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (device.online && device.accountBridge) {
                    Spacer(Modifier.width(6.dp))
                    TextButton(onClick = onOpenUsage, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                        Text("用量", fontSize = 12.5.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium)
                    }
                }
            }

            if (!device.online) {
                Spacer(Modifier.height(8.dp))
                Text("电脑离线，连接后可查看项目与会话", fontSize = 12.5.sp, color = TextMuted)
                return@Column
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth().background(Color(0xFFF1F5F9), RoundedCornerShape(12.dp)).padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val tabs = listOf("最近会话（${device.recent.size}）", "项目（${device.projects.size}）")
                for ((i, title) in tabs.withIndex()) {
                    val sel = tab == i
                    Box(
                        modifier = Modifier.weight(1f)
                            .then(if (sel) Modifier.shadow(1.dp, RoundedCornerShape(10.dp)) else Modifier)
                            .background(if (sel) Color.White else Color.Transparent, RoundedCornerShape(10.dp))
                            .clickable { tab = i }
                            .padding(vertical = 7.dp),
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

            if (tab == 0) {
                if (device.recent.isEmpty()) {
                    Text("暂无最近会话（或正在同步…）", fontSize = 13.sp, color = TextMuted, modifier = Modifier.padding(vertical = 14.dp, horizontal = 4.dp))
                }
                for (s in device.recent.take(20)) {
                    val sid = s.str("id")
                    val title = s.str("title").ifEmpty { "未命名会话" }
                    val projName = sessionProjectNames[sid].orEmpty()
                    val timeText = fmtDateTime(s.long("updatedAt"))
                    val subText = (if (projName.isNotBlank()) "$projName · " else "") + timeText
                    val tid = threadUuidFromSessionId(sid)
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { onOpenSession(sid, title) }.padding(vertical = 9.dp, horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(title, fontSize = 14.sp, color = TextMain, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(3.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(subText, fontSize = 11.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    if (s.bool("running") == true) {
                                        Spacer(Modifier.width(6.dp))
                                        Surface(shape = RoundedCornerShape(6.dp), color = Color(0xFFDCFCE7)) {
                                            Text("进行中", fontSize = 10.sp, color = Color(0xFF15803D), modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                                        }
                                    }
                                }
                            }
                            if (tid != null && device.accountBridge) {
                                TextButton(onClick = { onQuickSwitch(tid, title) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                                    Text("切号", fontSize = 12.5.sp, color = PrimaryBlue)
                                }
                            } else {
                                Text("›", fontSize = 18.sp, color = TextMuted, modifier = Modifier.padding(start = 6.dp))
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = BorderLight)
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
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { onOpenProject(pid, pname) }.padding(vertical = 10.dp, horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Home, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(pname, fontSize = 14.sp, color = TextMain, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (runningCount > 0) {
                                Surface(shape = RoundedCornerShape(6.dp), color = Color(0xFFDCFCE7)) {
                                    Text("${runningCount} 进行中", fontSize = 10.sp, color = Color(0xFF15803D), modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                                }
                                Spacer(Modifier.width(8.dp))
                            }
                            Text("${sessList.size}", fontSize = 12.sp, color = TextMuted)
                            Text("  ›", fontSize = 16.sp, color = TextMuted)
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = BorderLight)
                    }
                }
            }
        }
    }
}

private fun JsonObject.strOrDefault(key: String, def: String) = if (strOrNull(key).isNullOrEmpty()) def else str(key)
