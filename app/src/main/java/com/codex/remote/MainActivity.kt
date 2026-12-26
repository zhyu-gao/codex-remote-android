package com.codex.remote

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.codex.remote.ui.*
import com.codex.remote.ui.theme.CodexTheme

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
    val stack = remember { mutableStateListOf<Screen>(Screen.Login) }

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
}
