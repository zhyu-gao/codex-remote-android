package com.codex.remote.ui.components

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.codex.remote.ui.theme.*
import com.codex.remote.update.ApkMirrors
import com.codex.remote.update.UpdateChecker
import com.codex.remote.update.UpdateInfo
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun UpdateDialog(
    info: UpdateInfo,
    currentVersion: String,
    checker: UpdateChecker,
    onDismiss: () -> Unit,
    onIgnoreVersion: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var downloading by remember(info.tagName) { mutableStateOf(false) }
    var progress by remember(info.tagName) { mutableFloatStateOf(0f) }
    var statusMsg by remember(info.tagName) { mutableStateOf("") }
    var statusIsError by remember(info.tagName) { mutableStateOf(false) }
    var downloadedFile by remember(info.tagName) { mutableStateOf<File?>(if (checker.isAlreadyDownloaded(info)) checker.targetApkFile(info) else null) }
    var awaitingPermission by remember(info.tagName) { mutableStateOf(false) }
    var sourceMode by remember(info.tagName) { mutableStateOf(checker.getSourceMode()) }
    var activeSource by remember(info.tagName) { mutableStateOf("") }

    fun launchInstaller(file: File): Boolean {
        return try {
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            statusMsg = "无法打开系统安装器：" + (e.message ?: "") + "，可点下方浏览器下载手动安装"
            statusIsError = true
            false
        }
    }

    fun tryInstall(file: File) {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            awaitingPermission = true
            statusIsError = false
            statusMsg = "首次安装应用内更新需要允许「安装未知应用」权限，正在跳转系统设置…"
            try {
                val uri = Uri.parse("package:${context.packageName}")
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Exception) {
                try {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                } catch (e2: Exception) {
                    statusMsg = "无法跳转系统设置：" + (e2.message ?: "") + "，请手动在系统设置中允许本应用安装未知应用"
                    statusIsError = true
                }
            }
            return
        }
        awaitingPermission = false
        statusMsg = "正在调起系统安装器（覆盖安装，保留登录状态）…"
        statusIsError = false
        launchInstaller(file)
    }

    fun startDownloadAndInstall() {
        if (downloading) return
        scope.launch {
            downloading = true
            statusIsError = false
            statusMsg = "正在从 GitHub 下载安装包…"
            try {
                val f = checker.downloadApk(
                    info = info,
                    mode = sourceMode,
                    onProgress = { p -> progress = p },
                    onSourceChange = { label -> activeSource = label },
                )
                downloadedFile = f
                progress = 1f
                downloading = false
                statusMsg = "下载并校验完成，正在调起安装…"
                tryInstall(f)
            } catch (e: Exception) {
                downloading = false
                statusIsError = true
                statusMsg = e.message ?: "下载失败，请重试或使用浏览器下载"
            }
        }
    }

    DisposableEffect(lifecycleOwner, info.tagName) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && awaitingPermission) {
                if (Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()) {
                    awaitingPermission = false
                    val f = downloadedFile
                    if (f != null && f.exists()) {
                        statusIsError = false
                        statusMsg = "已获得安装权限，正在调起安装…"
                        launchInstaller(f)
                    }
                } else {
                    awaitingPermission = false
                    statusIsError = true
                    statusMsg = "安装未知应用权限未开启。可再次点击「安装」前往设置授权，或改用浏览器下载安装。"
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val sizeMb = if (info.apkSize > 0) "%.1f MB".format(info.apkSize / 1048576.0) else "安装包"

    Dialog(onDismissRequest = { if (!downloading) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = CardWhite,
            border = SoftBorder,
            modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp),
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BrandMark(size = 34.dp, rounded = 10.dp)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("发现新版本 v${info.versionName}", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = PrimaryBlue)
                        Text("当前 v$currentVersion · 更新包 $sizeMb", fontSize = 11.5.sp, color = TextMuted)
                    }
                }
                Spacer(Modifier.height(12.dp))

                Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (info.notes.isNotEmpty()) {
                        Surface(
                            color = SurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, BorderLight),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            MarkdownText(info.notes.take(2000), modifier = Modifier.padding(10.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    Text("下载加速源（失败会自动切换）：", fontSize = 12.sp, color = TextMuted)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for ((id, label) in ApkMirrors.MODE_LABELS) {
                            FilterChip(
                                selected = sourceMode == id,
                                onClick = { sourceMode = id; checker.setSourceMode(id) },
                                enabled = !downloading,
                                label = { Text(label, fontSize = 11.5.sp) },
                                modifier = Modifier.height(34.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Text("说明：安装包经 SHA256 强校验与系统签名校验，覆盖安装不会清除账号与数据。", fontSize = 11.5.sp, color = TextMuted, lineHeight = 16.sp)

                    if (downloading) {
                        val animDownload by animateFloatAsState(
                            targetValue = progress.coerceIn(0f, 1f),
                            animationSpec = tween(260),
                            label = "download-progress",
                        )
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(
                            progress = { animDownload },
                            modifier = Modifier.fillMaxWidth().height(7.dp).clip(PillShape),
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            "已下载 ${(progress * 100).toInt()}%" + (if (activeSource.isNotEmpty()) " · $activeSource" else ""),
                            fontSize = 11.5.sp, color = PrimaryBlue, fontWeight = FontWeight.Medium,
                        )
                    }

                    if (statusMsg.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(statusMsg, fontSize = 12.sp, color = if (statusIsError) DangerRed else SuccessGreen, lineHeight = 17.sp)
                    }
                }

                Spacer(Modifier.height(14.dp))

                if (downloadedFile != null && downloadedFile!!.exists() && !downloading) {
                    Button(
                        onClick = { tryInstall(downloadedFile!!) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                    ) { Text("安装已下载的 v${info.versionName}", fontWeight = FontWeight.SemiBold) }
                    Spacer(Modifier.height(6.dp))
                }

                Button(
                    onClick = { startDownloadAndInstall() },
                    enabled = !downloading,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (downloadedFile != null) SurfaceSubtle else PrimaryFill,
                        contentColor = if (downloadedFile != null) TextMain else Color.White,
                    ),
                ) {
                    Text(
                        if (downloading) "正在下载…" else if (downloadedFile != null) "重新下载安装包" else "立即下载并安装",
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        enabled = !downloading,
                        onClick = {
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.htmlUrl)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                            } catch (_: ActivityNotFoundException) {}
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                    ) { Text("浏览器下载", fontSize = 12.sp, color = PrimaryBlue) }

                    Row {
                        TextButton(
                            enabled = !downloading,
                            onClick = { onIgnoreVersion(info.tagName) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        ) { Text("忽略此版本", fontSize = 12.sp, color = TextMuted) }
                        TextButton(
                            enabled = !downloading,
                            onClick = onDismiss,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        ) { Text("稍后", fontSize = 12.sp, color = TextMain) }
                    }
                }
            }
        }
    }
}
