package com.codex.remote

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.codex.remote.notify.AppVisibility
import com.codex.remote.notify.MonitorService
import com.codex.remote.notify.NotifRouter
import com.codex.remote.notify.Notifier
import com.codex.remote.settings.SettingsRepo
import com.codex.remote.ui.*
import com.codex.remote.ui.components.AppLockGate
import com.codex.remote.ui.components.UpdateDialog
import com.codex.remote.ui.theme.CodexTheme
import com.codex.remote.ui.theme.PrimaryBlue
import com.codex.remote.update.UpdateChecker
import com.codex.remote.update.UpdateInfo
import com.codex.remote.update.VersionCompare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface Screen {
    data object Login : Screen
    data object Devices : Screen
    data object Settings : Screen
    data class Sessions(val deviceId: String, val projectId: String, val projectName: String) : Screen
    data class Chat(val deviceId: String, val sessionId: String, val title: String) : Screen
    data class Usage(val deviceId: String, val threadId: String, val title: String) : Screen
}

private data class NavEntry(val screen: Screen, val depth: Int)

class MainActivity : FragmentActivity() {

    private fun applySecureFlag() {
        val secure = SettingsRepo.get(this).secureScreen
        if (secure) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onResume() {
        super.onResume()
        applySecureFlag()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        applySecureFlag()
        Notifier.ensureChannels(this)
        handleDeepLink(intent)

        val container = (application as App).container
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    AppVisibility.foreground = true
                    if (container.auth.getToken().isNotEmpty()) container.bridge.onAppShow()
                }
                Lifecycle.Event.ON_STOP -> {
                    AppVisibility.foreground = false
                    container.bridge.onAppHide()
                }
                else -> {}
            }
        }
        lifecycle.addObserver(observer)

        setContent {
            val settings = remember { SettingsRepo.get(this@MainActivity) }
            val themeMode by settings.themeFlow.collectAsStateWithLifecycle()
            val accentColor by settings.accentColorFlow.collectAsStateWithLifecycle()
            val fontScaleMode by settings.chatFontScaleFlow.collectAsStateWithLifecycle()
            val systemDark = androidx.compose.ui.platform.LocalConfiguration.current.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
            val dark = when (themeMode) {
                "dark" -> true
                "system" -> systemDark
                else -> false
            }
            LaunchedEffect(dark) {
                val controller = WindowInsetsControllerCompat(window, window.decorView)
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
                window.statusBarColor = (if (dark) Color(0xFF0C1424) else Color(0xFFFCFDFF)).toArgb()
                window.navigationBarColor = (if (dark) Color(0xFF131D31) else Color(0xFFFFFFFF)).toArgb()
            }
            CodexTheme(
                dark = dark,
                chatFontScale = SettingsRepo.fontScaleFactor(fontScaleMode),
                accent = accentColor,
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AppNav(container)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    private fun handleDeepLink(intent: Intent?) {
        val openScreen = intent?.getStringExtra("open_screen")
        if (!openScreen.isNullOrEmpty()) {
            NotifRouter.routeScreen(openScreen)
        }
        val deviceId = intent?.getStringExtra("chat_device_id") ?: return
        val sessionId = intent.getStringExtra("chat_session_id") ?: return
        val title = intent.getStringExtra("chat_title").orEmpty()
        NotifRouter.route(deviceId, sessionId, title)
    }
}

@Composable
private fun AppNav(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val checker = remember { UpdateChecker(context.applicationContext) }
    val settings = remember { SettingsRepo.get(context.applicationContext) }

    var locked by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (settings.appLockEnabled && container.auth.getToken().isNotEmpty() &&
            System.currentTimeMillis() - settings.lastUnlockAt > 60_000L
        ) locked = true
    }
    if (locked) {
        AppLockGate(settings) { locked = false }
        return
    }

    val stack = remember { mutableStateListOf<Screen>(Screen.Login) }

    var updateDialogInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var statusDialog by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var checkJob by remember { mutableStateOf<Job?>(null) }
    var lastRootBackAt by remember { mutableLongStateOf(0L) }

    val deepLink by NotifRouter.target.collectAsState()
    val screenLink by NotifRouter.screen.collectAsState()
    var notifPermissionAsked by remember { mutableStateOf(false) }
    val notifPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notifPermissionAsked = true
    }

    fun triggerUpdateCheck(manual: Boolean) {
        if (checkJob?.isActive == true) return
        checkJob = scope.launch {
            if (manual) {
                checking = true
                statusDialog = "正在检查 GitHub 最新版本…"
            }
            try {
                val info = checker.fetchLatestRelease()
                val cur = checker.currentVersion()
                if (VersionCompare.isNewerVersion(info.tagName, cur)) {
                    if (manual || checker.getIgnoredTag() != info.tagName) {
                        statusDialog = null
                        updateDialogInfo = info
                    } else {
                        statusDialog = null
                    }
                } else if (manual) {
                    statusDialog = "当前已是最新版本（v$cur）。"
                }
            } catch (e: Exception) {
                if (manual) {
                    statusDialog = "检查更新失败：" + (e.message ?: "网络异常，请稍后重试")
                }
            } finally {
                checking = false
            }
        }
    }

    LaunchedEffect(Unit) {
        delay(2000)
        triggerUpdateCheck(manual = false)
    }

    fun navigateTo(s: Screen) {
        if (s is Screen.Devices) {
            stack.clear()
            stack.add(s)
        } else if (stack.lastOrNull() != s) {
            stack.add(s)
        }
    }

    fun pop() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    BackHandler(enabled = stack.size > 1) { pop() }
    BackHandler(enabled = stack.size <= 1) {
        val now = System.currentTimeMillis()
        if (now - lastRootBackAt < 2000) {
            (context as? Activity)?.moveTaskToBack(true)
        } else {
            lastRootBackAt = now
            Toast.makeText(context, "再按一次返回桌面（保持登录与连接）", Toast.LENGTH_SHORT).show()
        }
    }

    val top = stack.lastOrNull() ?: Screen.Login

    LaunchedEffect(top) {
        if (top is Screen.Devices) {
            MonitorService.start(context)
            if (Build.VERSION.SDK_INT >= 33 && !notifPermissionAsked &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionAsked = true
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else if (top is Screen.Login) {
            MonitorService.stop(context)
        }
    }

    LaunchedEffect(deepLink, top) {
        val t = deepLink
        if (t != null && top !is Screen.Login) {
            stack.clear()
            stack.add(Screen.Devices)
            stack.add(Screen.Chat(t.deviceId, t.sessionId, t.title))
            NotifRouter.consume()
        }
    }

    LaunchedEffect(screenLink, top) {
        val s = screenLink
        if (s != null && top !is Screen.Login) {
            when (s) {
                "settings" -> {
                    stack.clear()
                    stack.add(Screen.Devices)
                    stack.add(Screen.Settings)
                }
                "devices" -> {
                    stack.clear()
                    stack.add(Screen.Devices)
                }
            }
            NotifRouter.consumeScreen()
        }
    }

    val navState = NavEntry(top, stack.size)
    AnimatedContent(
        targetState = navState,
        contentKey = { it.screen },
        transitionSpec = {
            val isAuthSwap = initialState.screen is Screen.Login || targetState.screen is Screen.Login
            if (isAuthSwap) {
                fadeIn(tween(240)) togetherWith fadeOut(tween(180))
            } else if (targetState.depth >= initialState.depth) {
                (slideInHorizontally(tween(240)) { it / 5 } + fadeIn(tween(220))) togetherWith
                    (slideOutHorizontally(tween(220)) { -it / 8 } + fadeOut(tween(180)))
            } else {
                (slideInHorizontally(tween(240)) { -it / 8 } + fadeIn(tween(220))) togetherWith
                    (slideOutHorizontally(tween(220)) { it / 5 } + fadeOut(tween(180)))
            }
        },
        label = "screen-nav",
    ) { state ->
        when (val screen = state.screen) {
            is Screen.Login -> LoginScreen(
                auth = container.auth, bridge = container.bridge,
                onLoginSuccess = { navigateTo(Screen.Devices) },
            )
            is Screen.Devices -> DevicesScreen(
                auth = container.auth, bridge = container.bridge,
                onOpenProject = { did, pid, pname -> navigateTo(Screen.Sessions(did, pid, pname)) },
                onOpenSession = { did, sid, t -> navigateTo(Screen.Chat(did, sid, t)) },
                onOpenUsage = { did, tid, t -> navigateTo(Screen.Usage(did, tid, t)) },
                onLogout = {
                    MonitorService.stop(context)
                    stack.clear()
                    stack.add(Screen.Login)
                },
                onCheckUpdate = { triggerUpdateCheck(manual = true) },
                onOpenSettings = { navigateTo(Screen.Settings) },
                onEnableNotifications = {
                    val missingPermission = Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    val canAskAgain = !notifPermissionAsked || (context as? Activity)?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true
                    if (missingPermission && canAskAgain) {
                        notifPermissionAsked = true
                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        try {
                            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            })
                        } catch (_: Exception) {
                            Toast.makeText(context, "请到系统设置中开启本应用通知", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
            )
            is Screen.Sessions -> SessionsScreen(
                bridge = container.bridge, deviceId = screen.deviceId, projectId = screen.projectId, projectName = screen.projectName,
                onBack = { pop() },
                onOpenSession = { sid, t -> navigateTo(Screen.Chat(screen.deviceId, sid, t)) },
            )
            is Screen.Chat -> ChatScreen(
                bridge = container.bridge, deviceId = screen.deviceId, sessionId = screen.sessionId, title = screen.title,
                onBack = { pop() },
                onOpenUsage = { tid -> navigateTo(Screen.Usage(screen.deviceId, tid, screen.title)) },
                onOpenSession = { did, sid, t -> navigateTo(Screen.Chat(did, sid, t)) },
            )
            is Screen.Usage -> UsageScreen(
                bridge = container.bridge, deviceId = screen.deviceId, threadId = screen.threadId, title = screen.title,
                onBack = { pop() },
            )
            is Screen.Settings -> SettingsScreen(
                auth = container.auth, bridge = container.bridge, settings = settings,
                onBack = { pop() },
                onCheckUpdate = { triggerUpdateCheck(manual = true) },
                onLogout = {
                    MonitorService.stop(context)
                    stack.clear()
                    stack.add(Screen.Login)
                },
            )
        }
    }

    statusDialog?.let { msg ->
        AlertDialog(
            onDismissRequest = { if (!checking) statusDialog = null },
            title = { Text(if (checking) "检查更新" else "版本更新") },
            text = { Text(msg) },
            confirmButton = {
                TextButton(enabled = !checking, onClick = { statusDialog = null }) { Text("确定", color = PrimaryBlue) }
            },
        )
    }

    updateDialogInfo?.let { info ->
        UpdateDialog(
            info = info,
            currentVersion = checker.currentVersion(),
            checker = checker,
            onDismiss = { updateDialogInfo = null },
            onIgnoreVersion = { tag ->
                checker.setIgnoredTag(tag)
                updateDialogInfo = null
            },
        )
    }
}
