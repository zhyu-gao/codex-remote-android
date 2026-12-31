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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codex.remote.net.AuthRepo
import com.codex.remote.net.RemoteBridge
import com.codex.remote.notify.Notifier
import com.codex.remote.protocol.bool
import com.codex.remote.protocol.long
import com.codex.remote.protocol.str
import com.codex.remote.settings.SettingsRepo
import com.codex.remote.ui.components.QuickPromptsSheet
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.io.File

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
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val devices by bridge.devices.collectAsStateWithLifecycle()
    val wsConnected by bridge.connected.collectAsStateWithLifecycle()
    val wsReconnecting by bridge.reconnecting.collectAsStateWithLifecycle()
    val lastDisconnect by bridge.lastDisconnectReason.collectAsStateWithLifecycle()
    val theme by settings.themeFlow.collectAsStateWithLifecycle()
    val accent by settings.accentColorFlow.collectAsStateWithLifecycle()
    val fontMode by settings.chatFontScaleFlow.collectAsStateWithLifecycle()
    val voiceLang by settings.voiceLangFlow.collectAsStateWithLifecycle()
    val predictionsEnabled by settings.predictionsFlow.collectAsStateWithLifecycle()
    var notifHealth by remember { mutableStateOf(Notifier.checkHealth(context)) }
    var quickSheetOpen by remember { mutableStateOf(false) }
    var cacheBytes by remember { mutableLongStateOf(calcCacheBytes(context)) }
    var draftCount by remember { mutableIntStateOf(SettingsRepo.getDraftCount(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notifHealth = Notifier.checkHealth(context)
                cacheBytes = calcCacheBytes(context)
                draftCount = SettingsRepo.getDraftCount(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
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
                    Spacer(Modifier.height(12.dp))

                    Text("主题强调色", fontSize = 13.sp, color = TextMain, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        val accents = listOf(
                            Triple("blue", "海蓝", Color(0xFF2563EB)),
                            Triple("indigo", "靛紫", Color(0xFF4F46E5)),
                            Triple("emerald", "翠绿", Color(0xFF059669)),
                        )
                        for ((value, label, swatch) in accents) {
                            val sel = accent == value
                            Surface(
                                shape = PillShape,
                                color = if (sel) StatusBlueBg else StatusSlateBg,
                                border = BorderStroke(1.dp, if (sel) swatch else BorderLight),
                                modifier = Modifier.weight(1f).clip(PillShape).clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    settings.accentColor = value
                                },
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                ) {
                                    Box(Modifier.size(9.dp).background(swatch, CircleShape))
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        label,
                                        fontSize = 12.sp,
                                        color = if (sel) TextMain else TextMuted,
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(thickness = 0.5.dp, color = DividerSoft)
                    Spacer(Modifier.height(12.dp))

                    Text("语音听写语言", fontSize = 13.sp, color = TextMain, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        val langs = listOf("zh-CN" to "中文", "en-US" to "English", "" to "跟随系统")
                        for ((value, label) in langs) {
                            val sel = voiceLang == value
                            Surface(
                                shape = PillShape,
                                color = if (sel) StatusBlueBg else StatusSlateBg,
                                border = BorderStroke(1.dp, if (sel) PrimaryBlue else BorderLight),
                                modifier = Modifier.weight(1f).clip(PillShape).clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    settings.voiceLang = value
                                },
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 7.dp)) {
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

                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(thickness = 0.5.dp, color = DividerSoft)
                    Spacer(Modifier.height(8.dp))
                    SwitchRow(
                        title = "自动推荐下一句",
                        subtitle = "回合结束后在输入框内显示浅灰推荐提示，点「填入」一键使用（消耗一次低推理请求，需 Cockpit v1.7.4+）",
                        checked = predictionsEnabled,
                        onCheckedChange = { settings.predictionsEnabled = it },
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = DividerSoft, modifier = Modifier.padding(top = 8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { quickSheetOpen = true }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("管理快捷指令", fontSize = 13.5.sp, color = TextMain, fontWeight = FontWeight.Medium)
                            Text("添加、编辑或删除自定义常用提示词", fontSize = 11.5.sp, color = TextMuted)
                        }
                        Text("›", fontSize = 18.sp, color = SubtleChevron)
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
                SettingsCard(title = "通知与后台状态") {
                    HealthRow("系统通知总开关", notifHealth.appEnabled)
                    HealthRow("审批请求提醒渠道", notifHealth.approvalEnabled)
                    HealthRow("任务完成提醒渠道", notifHealth.taskDoneEnabled)
                    HealthRow("电池优化白名单（后台保活）", notifHealth.ignoringBatteryOpt, warnWhenFalse = true)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("长连接状态", fontSize = 12.5.sp, color = TextMain, modifier = Modifier.weight(1f))
                        val (connLabel, connBg, connFg) = when {
                            wsConnected -> Triple("已连接", StatusGreenBg, StatusGreenText)
                            wsReconnecting -> Triple("重连中", StatusAmberBg, StatusAmberText)
                            else -> Triple("未连接", StatusRedBg, StatusRedText)
                        }
                        StatusPill(connLabel, connBg, connFg, fontSize = 10.5.sp)
                    }
                    if (lastDisconnect.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = StatusAmberBg,
                            border = BorderStroke(1.dp, StatusAmberBorder),
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        ) {
                            Text(
                                "最近断连：$lastDisconnect",
                                fontSize = 11.sp,
                                color = StatusAmberText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            shape = PillShape,
                            color = PrimaryFill,
                            modifier = Modifier.weight(1f).clip(PillShape).clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val ok = Notifier.sendTestNotification(context)
                                status = if (ok) "已发送测试通知，请查看通知栏" else "发送失败：请先开启系统通知权限"
                            },
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                Text("测试通知", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Surface(
                            shape = PillShape,
                            color = StatusBlueBg,
                            border = BorderStroke(1.dp, StatusBlueBorder),
                            modifier = Modifier.weight(1f).clip(PillShape).clickable {
                                try {
                                    context.startActivity(
                                        android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                            putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        },
                                    )
                                } catch (_: Exception) {
                                    status = "请到系统设置中开启通知"
                                }
                            },
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                Text("通知设置", fontSize = 12.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium)
                            }
                        }
                        Surface(
                            shape = PillShape,
                            color = StatusSlateBg,
                            border = BorderStroke(1.dp, BorderLight),
                            modifier = Modifier.weight(1f).clip(PillShape).clickable {
                                try {
                                    context.startActivity(
                                        android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        },
                                    )
                                } catch (_: Exception) {
                                    try {
                                        context.startActivity(
                                            android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                                data = android.net.Uri.parse("package:${context.packageName}")
                                                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                            },
                                        )
                                    } catch (_: Exception) {
                                        status = "请到系统设置将本应用设为后台无限制"
                                    }
                                }
                            },
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                Text("电池保活", fontSize = 12.sp, color = TextMain, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "提示：部分定制系统会在息屏后冻结后台网络。请在多任务界面锁定本应用，并关闭省电策略或开启自启动。",
                        fontSize = 11.sp,
                        color = TextMuted,
                        lineHeight = 16.sp,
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
                        fun pickTime(current: String, onPicked: (String) -> Unit) {
                            val parts = current.split(":")
                            val initH = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 23
                            val initM = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
                            android.app.TimePickerDialog(
                                context,
                                { _, h, m -> onPicked(String.format(java.util.Locale.CHINA, "%02d:%02d", h, m)) },
                                initH,
                                initM,
                                true,
                            ).show()
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("从", fontSize = 12.sp, color = TextMuted)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = SurfaceElevated,
                                border = BorderStroke(1.dp, BorderLight),
                                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable {
                                    pickTime(dndStart) { dndStart = it; settings.dndStart = it }
                                },
                            ) {
                                Text(
                                    dndStart.ifBlank { "23:00" },
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextMain,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                )
                            }
                            Text("到", fontSize = 12.sp, color = TextMuted)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = SurfaceElevated,
                                border = BorderStroke(1.dp, BorderLight),
                                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable {
                                    pickTime(dndEnd) { dndEnd = it; settings.dndEnd = it }
                                },
                            ) {
                                Text(
                                    dndEnd.ifBlank { "08:00" },
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextMain,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                )
                            }
                            Text("点击选择", fontSize = 11.sp, color = TextMuted)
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
                            onValueChange = { pairCode = formatPairCode(it) },
                            placeholder = { Text("XXXX-XXXX-XXXX-XXXX", fontSize = 11.5.sp, color = TextMuted) },
                            trailingIcon = {
                                if (pairCode.isNotEmpty()) {
                                    Text(
                                        "×",
                                        fontSize = 15.sp,
                                        color = TextMuted,
                                        modifier = Modifier.clickable { pairCode = "" }.padding(horizontal = 8.dp),
                                    )
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = StatusBlueBg,
                            border = BorderStroke(1.dp, StatusBlueBorder),
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable {
                                val pasted = clipboard.getText()?.text.orEmpty()
                                val fmt = formatPairCode(pasted)
                                if (fmt.isNotEmpty()) {
                                    pairCode = fmt
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                } else {
                                    status = "剪贴板中没有可用的固定码"
                                }
                            },
                        ) {
                            Text("粘贴", fontSize = 12.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp))
                        }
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
                SettingsCard(title = "本地存储与缓存") {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("临时文件与快照缓存", fontSize = 13.5.sp, color = TextMain, fontWeight = FontWeight.Medium)
                            Text(
                                "占用 ${fmtByteSize(cacheBytes)} · 未发送草稿 $draftCount 条（清理不退出登录）",
                                fontSize = 11.5.sp,
                                color = TextMuted,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        Surface(
                            shape = PillShape,
                            color = StatusBlueBg,
                            border = BorderStroke(1.dp, StatusBlueBorder),
                            modifier = Modifier.clip(PillShape).clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                clearAppCaches(context)
                                cacheBytes = calcCacheBytes(context)
                                status = "已清理临时导出文件、更新包与快照缓存"
                            },
                        ) {
                            Text("清理", fontSize = 12.sp, color = PrimaryBlue, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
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

    if (quickSheetOpen) {
        QuickPromptsSheet(
            onPick = {},
            onDismiss = { quickSheetOpen = false },
            manageOnly = true,
        )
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
    var showPwd by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val visual = if (showPwd) VisualTransformation.None else PasswordVisualTransformation()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardWhite,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("修改密码", color = TextMain, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { showPwd = !showPwd }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                    Text(if (showPwd) "隐藏" else "显示", fontSize = 12.sp, color = PrimaryBlue)
                }
            }
        },
        text = {
            Column {
                OutlinedTextField(
                    value = current, onValueChange = { current = it },
                    label = { Text("当前密码") },
                    visualTransformation = visual,
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = next, onValueChange = { next = it },
                    label = { Text("新密码（至少 12 位）") },
                    visualTransformation = visual,
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = confirm, onValueChange = { confirm = it },
                    label = { Text("确认新密码") },
                    visualTransformation = visual,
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

@Composable
private fun HealthRow(label: String, ok: Boolean, warnWhenFalse: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 12.5.sp, color = TextMain, modifier = Modifier.weight(1f))
        val bg = when {
            ok -> StatusGreenBg
            warnWhenFalse -> StatusAmberBg
            else -> StatusRedBg
        }
        val fg = when {
            ok -> StatusGreenText
            warnWhenFalse -> StatusAmberText
            else -> StatusRedText
        }
        StatusPill(if (ok) "已开启" else if (warnWhenFalse) "建议开启" else "未开启", bg, fg, fontSize = 10.5.sp)
    }
}

private fun formatPairCode(raw: String): String {
    val clean = raw.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(16)
    return clean.chunked(4).joinToString("-")
}

private fun dirSize(dir: File?): Long {
    if (dir == null || !dir.exists()) return 0L
    if (dir.isFile) return dir.length()
    return dir.listFiles()?.sumOf { dirSize(it) } ?: 0L
}

private fun calcCacheBytes(context: android.content.Context): Long {
    val shareDir = File(context.cacheDir, "share")
    val updatesExt = File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "updates")
    val snapRaw = context.getSharedPreferences("codex_remote_cache", android.content.Context.MODE_PRIVATE)
        .getString("cached_devices_v1", "").orEmpty().toByteArray(Charsets.UTF_8).size.toLong()
    return dirSize(shareDir) + dirSize(updatesExt) + snapRaw
}

private fun clearAppCaches(context: android.content.Context) {
    runCatching { File(context.cacheDir, "share").deleteRecursively() }
    runCatching {
        val updatesExt = File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "updates")
        updatesExt.deleteRecursively()
    }
    runCatching {
        context.getSharedPreferences("codex_remote_cache", android.content.Context.MODE_PRIVATE)
            .edit().clear().apply()
    }
}
