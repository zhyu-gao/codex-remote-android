package com.codex.remote.ui.components

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.codex.remote.settings.SettingsRepo
import com.codex.remote.ui.theme.*

/** 生物识别应用锁：解锁后 60 秒内切回不重复验证 */
@Composable
fun AppLockGate(settings: SettingsRepo, onUnlocked: () -> Unit) {
    val context = LocalContext.current
    var error by remember { mutableStateOf("") }
    var promptKey by remember { mutableIntStateOf(0) }

    fun launchBiometric() {
        val activity = context as? FragmentActivity ?: run {
            error = "当前环境不支持生物识别解锁"
            return
        }
        val can = BiometricManager.from(context)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        if (can != BiometricManager.BIOMETRIC_SUCCESS) {
            error = "设备未录入指纹或面容，可在设置中关闭应用锁"
            return
        }
        try {
            val executor = ContextCompat.getMainExecutor(context)
            val prompt = BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    settings.lastUnlockAt = System.currentTimeMillis()
                    onUnlocked()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    error = errString.toString()
                }
                override fun onAuthenticationFailed() {
                    error = "指纹或面容未匹配，请重试"
                }
            })
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle("解锁 Codex Remote")
                .setSubtitle("验证身份后查看远程会话与审批")
                .setNegativeButtonText("取消")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                .build()
            prompt.authenticate(info)
            error = ""
        } catch (e: Exception) {
            error = e.message ?: "无法启动生物识别"
        }
    }

    LaunchedEffect(promptKey) { launchBiometric() }

    Box(
        modifier = Modifier.fillMaxSize().background(BgLight),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(280.dp)
                .background(
                    Brush.radialGradient(
                        listOf(Color(0x282563EB), Color.Transparent),
                    ),
                    CircleShape,
                ),
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(28.dp)) {
            BrandMark(size = 72.dp, rounded = 22.dp)
            Spacer(Modifier.height(18.dp))
            Text("应用已锁定", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = TextMain)
            Spacer(Modifier.height(6.dp))
            Text("验证指纹或面容以查看会话与审批", fontSize = 13.sp, color = TextMuted, textAlign = TextAlign.Center)
            if (error.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                StatusPill(error, StatusRedBg, StatusRedText, fontSize = 11.5.sp)
            }
            Spacer(Modifier.height(24.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(BrandButtonGradient)
                    .clickable { promptKey++ }
                    .padding(horizontal = 28.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("重新验证", fontSize = 14.5.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
