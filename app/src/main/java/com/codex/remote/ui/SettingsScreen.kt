package com.codex.remote.ui

import androidx.compose.animation.animateContentSize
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codex.remote.net.AuthRepo
import com.codex.remote.net.RemoteBridge
import com.codex.remote.protocol.bool
import com.codex.remote.protocol.long
import com.codex.remote.protocol.str
import com.codex.remote.settings.SettingsRepo
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    auth: AuthRepo,
    bridge: RemoteBridge,
    settings: SettingsRepo,
    onBack: () -> Unit,
    onCheckUpdate: () -> Unit,
    onLogout: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val devices by bridge.devices.collectAsStateWithLifecycle()
    val theme by settings.themeFlow.collectAsStateWithLifecycle()
    val fontMode by settings.chatFontScaleFlow.collectAsStateWithLifecycle()
    val predictionsEnabled by settings.predictionsFlow.collectAsStateWithLifecycle()
    var lock by remember { mutableStateOf(settings.appLockEnabled) }
    var secure by remember { mutableStateOf(settings.secureScreen) }
    var dnd by remember { mutableStateOf(settings.dndEnabled) }
    var dndStart by remember { mutableStateOf(settings.dndStart) }
    var dndEnd by remember { mutableStateOf(settings.dndEnd) }
    var meName by remember { mutableStateOf("") }
    var logins by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var pairCode by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var pwdDialog by remember { mutableStateOf(false) }
    var confirmUnbind by remember { mutableStateOf<String?>(null) }
    var confirmLogout by remember { mutableStateOf(false) }
    val appVersion = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "—"
    }

    fun refreshAccount() {
        scope.launch {
            try {
                meName = auth.me()?.str("username") ?: ""
                logins = auth.logins()
            } catch (e: Exception) {
                status = "读取账号信息失败：${e.message ?: "网络异常"}"
            }
        }
    }

    LaunchedEffect(Unit) { refreshAccount() }

    Scaffold(
        topBar = {
            Column(modifier = Modifier.background(HeaderSoftGradient)) {
                TopAppBar(
                    title = {
                        Column {
                            Text("设置", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextMain)
                            if (meName.isNotEmpty()) Text(meName, fontSize = 11.sp, color = TextMuted)
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = PrimaryBlue)
                        }
                    },
                    actions = {
                        IconButton(onClick = { refreshAccount() }) {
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
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                refreshAccount()
                bridge.refresh()
                scope.launch { kotlinx.coroutines.delay(700); refreshing = false }
            },
            modifier = Modifier.fillMaxSize().padding(inner),
        ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            if (status.isNotEmpty()) {
                item {
                    Surface(
                        shape = InnerCardShape,
                        color = StatusBlueBg,
                        border = BorderStroke(1.dp, StatusBlueBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                        ) {
                            Text(status, fontSize = 12.5.sp, color = TextMain, modifier = Modifier.weight(1f))
                            TextButton(onClick = { status = "" }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text("关闭", fontSize = 12.sp, color = PrimaryBlue)
                            }
                        }
                    }
                }
            }

            item {
                SettingsCard(title = "外观与阅读") {
                    Text("主题模式", fontSize = 13.sp, color = TextMain, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        val modes = listOf(
                            Triple("light", "浅色", Color(0xFFFDE68A)),
                            Triple("dark", "深色", Color(0xFF334155)),
                            Triple("system", "跟随系统", Color(0xFF60A5FA)),
                        )
                        for ((value, label, dot) in modes) {
                            val sel = theme == value
                            Surface(
                                shape = PillShape,
                                color = if (sel) PrimaryFill else StatusSlateBg,
                                border = if (sel) null else BorderStroke(1.dp, BorderLight),
                                modifier = Modifier.weight(1f).clip(PillShape).clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    settings.themeMode = value
                                },
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                ) {
                                    Box(Modifier.size(8.dp).background(if (sel) Color.White else dot, CircleShape))
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        label,
                                        fontSize = 12.sp,
                                        color = if (sel) Color.White else TextMain,
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(thickness = 0.5.dp, color = DividerSoft)
                    Spacer(Modifier.height(12.dp))

                    Text("对话字号", fontSize = 13.sp, color = TextMain, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        val scales = listOf("compact" to "紧凑", "normal" to "标准", "large" to "偏大")
                        for ((value, label) in scales) {
                            val sel = fontMode == value
                            Surface(
                                shape = PillShape,
                                color = if (sel) StatusBlueBg else StatusSlateBg,
                                border = BorderStroke(1.dp, if (sel) PrimaryBlue else BorderLight),
                                modifier = Modifier.weight(1f).clip(PillShape).clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    settings.chatFontScale = value
                                },
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(vertical = 7.dp),
                                ) {
                                    Text(
                                        label,
                                        fontSize = 12.sp,
                                        color = if (sel) PrimaryBlue else TextMuted,
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    val previewFactor = SettingsRepo.fontScaleFactor(fontMode)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SurfaceElevated,
                        border = BorderStroke(1.dp, BorderLight),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                            Text(
                                "预览：已完成模块重构并通过全部单元测试。",
                                fontSize = (13.5f * previewFactor).sp,
                                color = TextMain,
                                lineHeight = (19f * previewFactor).sp,
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(thickness = 0.5.dp, color = DividerSoft)
                    Spacer(Modifier.height(8.dp))
                    SwitchRow(
                        title = "自动推荐下一句",
                        subtitle = "回合结束后在输入框内显示浅灰推荐提示，点「填入」一键使用（消耗一次低推理请求，需 Cockpit v1.7.4+）",
                        checked = predictionsEnabled,
                        onCheckedChange = { settings.predictionsEnabled = it },
                    )
                }
            }

            item {
                SettingsCard(title = "安全与隐私") {
                    SwitchRow(
                        title = "生物识别应用锁",
                        subtitle = "切回 App 时需指纹 / 面容解锁，1 分钟内免重复验证",
                        checked = lock,
                        onCheckedChange = {
                            if (it && androidx.biometric.BiometricManager.from(context)
                                    .canAuthenticate(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK) != androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
                            ) {
                                status = "当前设备未录入指纹或面容，无法开启应用锁"
                            } else {
                                lock = it
                                settings.appLockEnabled = it
                                if (it) settings.lastUnlockAt = System.currentTimeMillis()
                            }
                        },
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = DividerSoft, modifier = Modifier.padding(vertical = 6.dp))
                    SwitchRow(
                        title = "防截屏与隐藏最近任务预览",
                        subtitle = "避免在任务切换器中暴露会话与审批内容",
                        checked = secure,
                        onCheckedChange = {
                            secure = it
                            settings.secureScreen = it
                            val win = (context as? android.app.Activity)?.window
                            if (it) win?.setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE, android.view.WindowManager.LayoutParams.FLAG_SECURE)
                            else win?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                        },
                    )
                }
            }

            item {
                SettingsCard(title = "通知免打扰") {
                    SwitchRow(
                        title = "免打扰时段",
                        subtitle = "时段内静音任务完成提醒，审批通知仍会送达",
                        checked = dnd,
                        onCheckedChange = {
                            dnd = it
                            settings.dndEnabled = it
                        },
                    )
                    if (dnd) {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("从", fontSize = 12.sp, color = TextMuted)
                            OutlinedTextField(
                                value = dndStart,
                                onValueChange = { dndStart = it; settings.dndStart = it },
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.width(86.dp),
                                placeholder = { Text("23:00", fontSize = 12.sp, color = TextMuted) },
                            )
                            Text("到", fontSize = 12.sp, color = TextMuted)
                            OutlinedTextField(
                                value = dndEnd,
                                onValueChange = { dndEnd = it; settings.dndEnd = it },
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.width(86.dp),
                                placeholder = { Text("08:00", fontSize = 12.sp, color = TextMuted) },
                            )
                        }
                        val timeRegex = remember { Regex("^([01]\\d|2[0-3]):[0-5]\\d$") }
                        val invalidTime = !timeRegex.matches(dndStart.trim()) || !timeRegex.matches(dndEnd.trim())
                        if (invalidTime) {
                            Spacer(Modifier.height(6.dp))
                            Text("请输入 24 小时制格式（如 23:00）", fontSize = 11.sp, color = WarnAmber)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val presets = listOf("23:00" to "08:00", "22:00" to "07:00", "00:00" to "09:00")
                            for ((s, e) in presets) {
                                val sel = dndStart == s && dndEnd == e
                                Surface(
                                    shape = PillShape,
                                    color = if (sel) StatusBlueBg else StatusSlateBg,
                                    modifier = Modifier.clickable {
                                        dndStart = s; dndEnd = e
                                        settings.dndStart = s; settings.dndEnd = e
                                    },
                                ) {
                                    Text(
                                        "$s–$e",
                                        fontSize = 11.sp,
                                        color = if (sel) PrimaryBlue else TextMuted,
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                SettingsCard(title = "登录设备（${logins.size}）") {
                    if (logins.isEmpty()) {
                        Text("正在加载…", fontSize = 12.sp, color = TextMuted)
                    } else {
                        for (row in logins) {
                            val id = row.str("id")
                            val current = row.bool("current") == true
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            row.str("name").ifEmpty { "未知设备" },
                                            fontSize = 13.sp,
                                            color = TextMain,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (current) {
                                            Spacer(Modifier.width(6.dp))
                                            StatusPill("本机", StatusGreenBg, StatusGreenText)
                                        }
                                    }
                                    val at = row.long("at") ?: 0L
                                    if (at > 0) {
                                        Text(fmtDateTime(at), fontSize = 10.5.sp, color = TextMuted)
                                    }
                                }
                                if (!current) {
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                busy = true
                                                try {
                                                    auth.revokeLogin(id)
                                                    status = "已登出该设备"
                                                    refreshAccount()
                                                } catch (e: Exception) {
                                                    status = "登出失败：${e.message ?: "网络异常"}"
                                                } finally {
                                                    busy = false
                                                }
                                            }
                                        },
                                        enabled = !busy,
                                    ) { Text("登出", fontSize = 12.sp, color = DangerRed) }
                                }
                            }
                            HorizontalDivider(thickness = 0.5.dp, color = DividerSoft)
                        }
                    }
                    TextButton(onClick = { pwdDialog = true }, modifier = Modifier.padding(top = 4.dp)) {
                        Text("修改密码", fontSize = 12.5.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium)
                    }
                }
            }

            item {
                val onlineCount = devices.count { it.online }
                SettingsCard(title = if (devices.isEmpty()) "绑定电脑" else "绑定电脑（$onlineCount/${devices.size} 在线）") {
                    Text("在电脑端远程控制页复制 16 位固定码，粘贴到下方绑定", fontSize = 12.sp, color = TextMuted)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = pairCode,
                            onValueChange = { pairCode = it.uppercase().take(32) },
                            placeholder = { Text("固定码", fontSize = 12.sp, color = TextMuted) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    try {
                                        val res = auth.pair(pairCode)
                                        pairCode = ""
                                        status = "绑定成功：${res?.str("name") ?: "新电脑"}"
                                        bridge.refresh()
                                    } catch (e: Exception) {
                                        status = "绑定失败：${e.message ?: "请核对固定码"}"
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy && pairCode.isNotBlank(),
                            shape = RoundedCornerShape(10.dp),
                        ) { Text("绑定", fontSize = 12.5.sp) }
                    }
                    if (devices.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        for (d in devices) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PulsingDot(
                                    color = if (d.online) SuccessGreen else DisabledContent,
                                    size = 7.dp,
                                    active = d.online,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(d.name, fontSize = 13.sp, color = TextMain, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                TextButton(onClick = { confirmUnbind = d.id }) { Text("解绑", fontSize = 12.sp, color = DangerRed) }
                            }
                        }
                    }
                }
            }

            item {
                SettingsCard(title = "关于") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BrandMark(size = 38.dp, rounded = 11.dp)
                        Spacer(Modifier.width(11.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Codex Remote", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = TextMain)
                            Text(auth.getBase(), fontSize = 11.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        StatusPill("v$appVersion", StatusBlueBg, PrimaryBlue, fontSize = 11.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(thickness = 0.5.dp, color = DividerSoft)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onCheckUpdate() }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("检查更新", fontSize = 13.5.sp, color = TextMain, modifier = Modifier.weight(1f))
                        Text("›", fontSize = 18.sp, color = SubtleChevron)
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = DividerSoft)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { confirmLogout = true }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("退出登录", fontSize = 13.5.sp, color = DangerRed, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Text("›", fontSize = 18.sp, color = SubtleChevron)
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
        }
    }

    if (pwdDialog) {
        ChangePasswordDialog(
            auth = auth,
            onDismiss = { pwdDialog = false },
            onDone = { msg ->
                pwdDialog = false
                status = msg
            },
        )
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            containerColor = CardWhite,
            title = { Text("退出登录", color = TextMain, fontWeight = FontWeight.Bold) },
            text = { Text("退出后将断开远程连接、停止后台任务监听并清除本机登录凭证，确定退出吗？", color = TextMain) },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    scope.launch {
                        bridge.stop(clearCachedDevices = true)
                        auth.logout()
                        onLogout()
                    }
                }) { Text("退出", color = DangerRed, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("取消", color = TextMuted) } },
        )
    }

    confirmUnbind?.let { did ->
        AlertDialog(
            onDismissRequest = { confirmUnbind = null },
            containerColor = CardWhite,
            title = { Text("解绑电脑", color = TextMain, fontWeight = FontWeight.Bold) },
            text = { Text("解绑后这台电脑需要重新输入固定码才能连接，确认继续？", color = TextMain) },
            confirmButton = {
                TextButton(onClick = {
                    val target = did
                    confirmUnbind = null
                    scope.launch {
                        busy = true
                        try {
                            auth.unbind(target)
                            status = "已解绑"
                            bridge.refresh()
                        } catch (e: Exception) {
                            status = "解绑失败：${e.message ?: "网络异常"}"
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("确认解绑", color = DangerRed) }
            },
            dismissButton = { TextButton(onClick = { confirmUnbind = null }) { Text("取消", color = TextMuted) } },
        )
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = CardShape,
        color = CardWhite,
        border = SoftBorder,
        modifier = Modifier.fillMaxWidth().softCardShadow(1.5.dp).animateContentSize(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(3.5.dp)
                        .height(14.dp)
                        .clip(PillShape)
                        .background(BrandGradient),
                )
                Spacer(Modifier.width(7.dp))
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = PrimaryBlue)
            }
            Spacer(Modifier.height(11.dp))
            content()
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, color = TextMain, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 11.sp, color = TextMuted, modifier = Modifier.padding(top = 2.dp))
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ChangePasswordDialog(auth: AuthRepo, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardWhite,
        title = { Text("修改密码", color = TextMain, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                OutlinedTextField(
                    value = current, onValueChange = { current = it },
                    label = { Text("当前密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = next, onValueChange = { next = it },
                    label = { Text("新密码（至少 12 位）") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = confirm, onValueChange = { confirm = it },
                    label = { Text("确认新密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                )
                if (error.isNotEmpty()) {
                    Text(error, fontSize = 11.5.sp, color = DangerRed, modifier = Modifier.padding(top = 6.dp))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                if (next.length < 12) { error = "新密码至少 12 位"; return@TextButton }
                if (next != confirm) { error = "两次输入的新密码不一致"; return@TextButton }
                scope.launch {
                    busy = true
                    error = ""
                    try {
                        auth.changePassword(current, next)
                        onDone("密码已修改，其他登录设备需重新登录")
                    } catch (e: Exception) {
                        error = e.message ?: "修改失败"
                    } finally {
                        busy = false
                    }
                }
            }) { Text("保存", color = PrimaryBlue, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = TextMuted) } },
    )
}
