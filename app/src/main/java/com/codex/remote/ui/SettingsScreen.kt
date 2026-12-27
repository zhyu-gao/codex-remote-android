package com.codex.remote.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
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
    val scope = rememberCoroutineScope()
    val devices by bridge.devices.collectAsStateWithLifecycle()
    var theme by remember { mutableStateOf(settings.themeMode) }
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
            TopAppBar(
                title = {
                    Column {
                        Text("设置", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                        if (meName.isNotEmpty()) Text(meName, fontSize = 11.sp, color = TextMuted)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = PrimaryBlue) } },
                actions = {
                    IconButton(onClick = { refreshAccount() }) { Icon(Icons.Filled.Refresh, contentDescription = "刷新", tint = PrimaryBlue) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CardWhite),
            )
        },
        containerColor = BgLight,
    ) { inner ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(inner).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (status.isNotEmpty()) {
                item {
                    SettingsCard(title = "提示") {
                        Text(status, fontSize = 12.5.sp, color = TextMain)
                        TextButton(onClick = { status = "" }, modifier = Modifier.padding(top = 2.dp)) { Text("知道了", fontSize = 12.sp, color = PrimaryBlue) }
                    }
                }
            }

            item {
                SettingsCard(title = "外观") {
                    Text("主题模式", fontSize = 13.sp, color = TextMain, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val modes = listOf("light" to "浅色", "dark" to "深色", "system" to "跟随系统")
                        for ((value, label) in modes) {
                            val sel = theme == value
                            Surface(
                                shape = RoundedCornerShape(99.dp),
                                color = if (sel) PrimaryBlue else StatusSlateBg,
                                modifier = Modifier.clickable {
                                    theme = value
                                    settings.themeMode = value
                                },
                            ) {
                                Text(
                                    label, fontSize = 12.sp,
                                    color = if (sel) Color.White else TextMuted,
                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }

            item {
                SettingsCard(title = "安全与隐私") {
                    SwitchRow(
                        title = "生物识别应用锁",
                        subtitle = "切回 App 时需指纹 / 面容解锁，1 分钟内免重复验证",
                        checked = lock,
                        onCheckedChange = {
                            if (it && !androidx.biometric.BiometricManager.from(context)
                                    .canAuthenticate(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS) {
                                status = "当前设备未录入指纹或面容，无法开启应用锁"
                            } else {
                                lock = it
                                settings.appLockEnabled = it
                                if (it) settings.lastUnlockAt = System.currentTimeMillis()
                            }
                        },
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = BorderLight)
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
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("从", fontSize = 12.sp, color = TextMuted)
                            OutlinedTextField(
                                value = dndStart, onValueChange = { dndStart = it; settings.dndStart = it },
                                singleLine = true, modifier = Modifier.width(78.dp),
                                placeholder = { Text("23:00", fontSize = 12.sp) },
                            )
                            Text("到", fontSize = 12.sp, color = TextMuted)
                            OutlinedTextField(
                                value = dndEnd, onValueChange = { dndEnd = it; settings.dndEnd = it },
                                singleLine = true, modifier = Modifier.width(78.dp),
                                placeholder = { Text("08:00", fontSize = 12.sp) },
                            )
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
                                    Text(
                                        row.str("name").ifEmpty { "未知设备" } + (if (current) "（本机）" else ""),
                                        fontSize = 13.sp, color = TextMain, fontWeight = FontWeight.Medium,
                                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    )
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
                            HorizontalDivider(thickness = 0.5.dp, color = BorderLight)
                        }
                    }
                    TextButton(onClick = { pwdDialog = true }, modifier = Modifier.padding(top = 4.dp)) {
                        Text("修改密码", fontSize = 12.5.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium)
                    }
                }
            }

            item {
                SettingsCard(title = "绑定电脑") {
                    Text("在电脑端远程控制页复制 16 位固定码，粘贴到下方绑定", fontSize = 12.sp, color = TextMuted)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = pairCode, onValueChange = { pairCode = it.uppercase().take(32) },
                            placeholder = { Text("固定码", fontSize = 12.sp) },
                            singleLine = true, modifier = Modifier.weight(1f),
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
                        Spacer(Modifier.height(8.dp))
                        for (d in devices) {
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(d.name, fontSize = 13.sp, color = TextMain, modifier = Modifier.weight(1f), maxLines = 1)
                                TextButton(onClick = { confirmUnbind = d.id }) { Text("解绑", fontSize = 12.sp, color = DangerRed) }
                            }
                        }
                    }
                }
            }

            item {
                SettingsCard(title = "关于") {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onCheckUpdate() }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("检查更新", fontSize = 13.5.sp, color = TextMain, modifier = Modifier.weight(1f))
                        Text("›", fontSize = 18.sp, color = TextMuted)
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = BorderLight)
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            scope.launch {
                                auth.logout()
                                onLogout()
                            }
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("退出登录", fontSize = 13.5.sp, color = DangerRed, modifier = Modifier.weight(1f))
                        Text("›", fontSize = 18.sp, color = TextMuted)
                    }
                }
            }
            item { Spacer(Modifier.height(20.dp)) }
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

    confirmUnbind?.let { did ->
        AlertDialog(
            onDismissRequest = { confirmUnbind = null },
            title = { Text("解绑电脑", color = TextMain) },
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
            dismissButton = { TextButton(onClick = { confirmUnbind = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = CardShape,
        color = CardWhite,
        border = SoftBorder,
        modifier = Modifier.fillMaxWidth().softCardShadow(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PrimaryBlue)
            Spacer(Modifier.height(10.dp))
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
        title = { Text("修改密码", color = TextMain) },
        text = {
            Column {
                OutlinedTextField(value = current, onValueChange = { current = it }, label = { Text("当前密码") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = next, onValueChange = { next = it }, label = { Text("新密码（至少 12 位）") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = confirm, onValueChange = { confirm = it }, label = { Text("确认新密码") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true)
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
            }) { Text("保存", color = PrimaryBlue) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
