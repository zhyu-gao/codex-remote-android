package com.codex.remote.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codex.remote.net.AuthRepo
import com.codex.remote.net.RemoteBridge
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(auth: AuthRepo, bridge: RemoteBridge, onLoginSuccess: () -> Unit) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var baseUrl by remember { mutableStateOf(auth.getBase()) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var showServer by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
    }

    fun submit() {
        if (loading) return
        if (username.isBlank() || password.isEmpty()) {
            error = "请输入用户名和密码"
            return
        }
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        scope.launch {
            loading = true
            error = ""
            try {
                auth.login(baseUrl, username, password)
                bridge.start()
                onLoginSuccess()
            } catch (e: Exception) {
                error = e.message ?: "登录失败，请检查网络"
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) {
        val ok = auth.checkSession()
        checking = false
        if (ok) {
            onLoginSuccess()
        } else {
            bridge.stop(clearCachedDevices = true)
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = BgLight) {
        Box(modifier = Modifier.fillMaxSize()) {
            // 柔和品牌背景光晕
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-60).dp)
                    .size(300.dp)
                    .background(
                        Brush.radialGradient(
                            listOf(
                                if (LocalDarkTheme.current) Color(0x332563EB) else Color(0x262563EB),
                                Color.Transparent,
                            ),
                        ),
                        CircleShape,
                    ),
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .size(82.dp)
                        .shadow(16.dp, RoundedCornerShape(26.dp), ambientColor = Color(0x453B4FD8), spotColor = Color(0x453B4FD8))
                        .clip(RoundedCornerShape(26.dp))
                        .background(HeroGradient),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("›_", fontSize = 36.sp, color = Color(0xFF7DD3FC), fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(18.dp))
                Text("Codex Remote", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Text("远程查看会话、快捷审批与按会话切号", fontSize = 13.5.sp, color = TextMuted, modifier = Modifier.padding(top = 6.dp))

                Spacer(Modifier.height(28.dp))

                if (checking) {
                    Surface(
                        shape = PillShape,
                        color = CardWhite,
                        border = SoftBorder,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = PrimaryBlue)
                            Spacer(Modifier.width(12.dp))
                            Text("正在检查登录状态…", color = TextMuted, fontSize = 13.5.sp)
                        }
                    }
                }

                if (!checking) {
                    Card(
                        shape = CardShape,
                        colors = CardDefaults.cardColors(containerColor = CardWhite),
                        border = SoftBorder,
                        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(20.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(3.5.dp).height(16.dp).clip(PillShape).background(BrandGradient))
                                Spacer(Modifier.width(8.dp))
                                Text("账号密码登录", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextMain)
                            }
                            Spacer(Modifier.height(16.dp))
                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                label = { Text("用户名") },
                                trailingIcon = {
                                    if (username.isNotEmpty() && !loading) {
                                        IconButton(onClick = { username = "" }) {
                                            Icon(Icons.Filled.Clear, contentDescription = "清除", tint = TextMuted, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !loading,
                            )
                            Spacer(Modifier.height(12.dp))
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text("密码") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { submit() }),
                                trailingIcon = {
                                    TextButton(onClick = { passwordVisible = !passwordVisible }) {
                                        Text(if (passwordVisible) "隐藏" else "显示", fontSize = 12.sp, color = PrimaryBlue)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !loading,
                            )
                            if (error.isNotEmpty()) {
                                Spacer(Modifier.height(12.dp))
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = StatusRedBg,
                                    border = BorderStroke(1.dp, StatusRedBorder),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(error, color = StatusRedText, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp))
                                }
                            }
                            Spacer(Modifier.height(18.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (loading) Brush.linearGradient(listOf(DisabledSurface, DisabledSurface))
                                        else BrandButtonGradient,
                                    )
                                    .clickable(enabled = !loading) { submit() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (loading) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = PrimaryBlue)
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(
                                        if (loading) "正在登录…" else "登 录",
                                        fontSize = 15.sp,
                                        color = if (loading) TextMuted else Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }

                            Spacer(Modifier.height(10.dp))
                            TextButton(onClick = { showServer = !showServer }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                                Text(
                                    if (showServer) "收起服务器设置" else "服务器：${auth.getBase()}",
                                    fontSize = 12.sp,
                                    color = TextMuted,
                                    maxLines = 1,
                                )
                            }
                            if (showServer) {
                                OutlinedTextField(
                                    value = baseUrl,
                                    onValueChange = { baseUrl = it },
                                    label = { Text("服务器地址（https://…）") },
                                    trailingIcon = {
                                        if (baseUrl.isNotEmpty() && !loading) {
                                            IconButton(onClick = { baseUrl = "" }) {
                                                Icon(Icons.Filled.Clear, contentDescription = "清除", tint = TextMuted, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    TextButton(
                                        onClick = { baseUrl = AuthRepo.DEFAULT_BASE },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    ) {
                                        Text("恢复默认地址", fontSize = 11.5.sp, color = PrimaryBlue)
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill("端到端加密", StatusBlueBg, StatusBlueText, fontSize = 10.5.sp)
                        StatusPill("实时审批", StatusGreenBg, StatusGreenText, fontSize = 10.5.sp)
                        StatusPill("会话切号", StatusAmberBg, StatusAmberText, fontSize = 10.5.sp)
                    }
                    if (version.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        Text("Codex Remote v$version", fontSize = 11.sp, color = TextMuted)
                    }
                }
            }
        }
    }
}
