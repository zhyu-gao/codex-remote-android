package com.codex.remote.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codex.remote.net.AuthRepo
import com.codex.remote.net.RemoteBridge
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.Color

@Composable
fun LoginScreen(auth: AuthRepo, bridge: RemoteBridge, onLoginSuccess: () -> Unit) {
    val scope = rememberCoroutineScope()
    var baseUrl by remember { mutableStateOf(auth.getBase()) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var showServer by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        bridge.stop()
        val ok = auth.checkSession()
        checking = false
        if (ok) onLoginSuccess()
    }

    Surface(modifier = Modifier.fillMaxSize(), color = BgLight) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(78.dp)
                    .shadow(14.dp, RoundedCornerShape(24.dp), ambientColor = Color(0x403B4FD8), spotColor = Color(0x403B4FD8))
                    .clip(RoundedCornerShape(24.dp))
                    .background(HeroGradient),
                contentAlignment = Alignment.Center,
            ) {
                Text("›_", fontSize = 34.sp, color = Color(0xFF7DD3FC), fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(16.dp))
            Text("Codex Remote", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Text("远程查看会话、审批执行与切换账号", fontSize = 13.5.sp, color = TextMuted, modifier = Modifier.padding(top = 6.dp))

            Spacer(Modifier.height(28.dp))

            if (checking) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(24.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("正在检查登录状态…", color = TextMuted, fontSize = 14.sp)
                }
            }

            if (!checking) {
                Card(
                    shape = CardShape,
                    colors = CardDefaults.cardColors(containerColor = CardWhite),
                    border = SoftBorder,
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Text("账号密码登录", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
                        Spacer(Modifier.height(14.dp))
                        OutlinedTextField(
                            value = username, onValueChange = { username = it },
                            label = { Text("用户名") }, singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(), enabled = !loading,
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = password, onValueChange = { password = it },
                            label = { Text("密码") }, singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                TextButton(onClick = { passwordVisible = !passwordVisible }) { Text(if (passwordVisible) "隐藏" else "显示", fontSize = 12.sp) }
                            },
                            modifier = Modifier.fillMaxWidth(), enabled = !loading,
                        )
                        if (error.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            Text(error, color = DangerRed, fontSize = 13.sp)
                        }
                        Spacer(Modifier.height(18.dp))
                        Box(
                            modifier = Modifier.fillMaxWidth().height(50.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (loading) Brush.linearGradient(listOf(Color(0xFF94A3B8), Color(0xFF94A3B8))) else BrandButtonGradient)
                                .clickable(enabled = !loading) {
                                    if (username.isBlank() || password.isEmpty()) { error = "请输入用户名和密码"; return@clickable }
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
                                },
                            contentAlignment = Alignment.Center,
                        ) { Text(if (loading) "正在登录…" else "登 录", fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.SemiBold) }

                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = { showServer = !showServer }) {
                            Text(if (showServer) "收起服务器设置" else "服务器：${auth.getBase()}", fontSize = 12.sp, color = TextMuted, maxLines = 1)
                        }
                        if (showServer) {
                            OutlinedTextField(
                                value = baseUrl, onValueChange = { baseUrl = it },
                                label = { Text("服务器地址（https://…）") }, singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}
