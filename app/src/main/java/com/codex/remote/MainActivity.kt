package com.codex.remote

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.codex.remote.ui.*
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
    data class Sessions(val deviceId: String, val projectId: String, val projectName: String) : Screen
    data class Chat(val deviceId: String, val sessionId: String, val title: String) : Screen
    data class Usage(val deviceId: String, val threadId: String, val title: String) : Screen
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = true

        val container = (application as App).container
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (container.auth.getToken().isNotEmpty()) container.bridge.onAppShow()
                }
                Lifecycle.Event.ON_STOP -> container.bridge.onAppHide()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)

        setContent {
            CodexTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AppNav(container)
                }
            }
        }
    }
}

@Composable
private fun AppNav(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val checker = remember { UpdateChecker(context.applicationContext) }

    val stack = remember { mutableStateListOf<Screen>(Screen.Login) }

    var updateDialogInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var statusDialog by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var checkJob by remember { mutableStateOf<Job?>(null) }
    var lastRootBackAt by remember { mutableLongStateOf(0L) }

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
    when (top) {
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
                stack.clear()
                stack.add(Screen.Login)
            },
            onCheckUpdate = { triggerUpdateCheck(manual = true) },
        )
        is Screen.Sessions -> SessionsScreen(
            bridge = container.bridge, deviceId = top.deviceId, projectId = top.projectId, projectName = top.projectName,
            onBack = { pop() },
            onOpenSession = { sid, t -> navigateTo(Screen.Chat(top.deviceId, sid, t)) },
        )
        is Screen.Chat -> ChatScreen(
            bridge = container.bridge, deviceId = top.deviceId, sessionId = top.sessionId, title = top.title,
            onBack = { pop() },
            onOpenUsage = { tid -> navigateTo(Screen.Usage(top.deviceId, tid, top.title)) },
        )
        is Screen.Usage -> UsageScreen(
            bridge = container.bridge, deviceId = top.deviceId, threadId = top.threadId, title = top.title,
            onBack = { pop() },
        )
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
