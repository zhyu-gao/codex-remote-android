package com.codex.remote.ui.components

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.text.method.LinkMovementMethod
import android.widget.TextView
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.codex.remote.markdown.MdSegment
import com.codex.remote.markdown.splitMarkdownSegments
import com.codex.remote.ui.theme.*
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.ext.tasklist.TaskListPlugin
import io.noties.markwon.linkify.LinkifyPlugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Renders markdown with full GFM support:
 * - prose (headings, bold/italic, lists, task lists, tables, blockquotes, inline code, links) via Markwon
 * - fenced code blocks as dedicated Compose cards with syntax highlighting + copy/wrap/collapse
 */
@Composable
fun MarkdownText(markdown: String, isUser: Boolean = false, modifier: Modifier = Modifier) {
    if (markdown.isEmpty()) return
    val segments = remember(markdown) { splitMarkdownSegments(markdown) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (seg in segments) {
            when (seg) {
                is MdSegment.Prose -> ProseMarkdown(text = seg.text, isUser = isUser, modifier = Modifier.fillMaxWidth())
                is MdSegment.Code -> CodeBlockCard(lang = seg.lang, code = seg.code, isUser = isUser)
            }
        }
    }
}

@Composable
private fun rememberProseMarkwon(isUser: Boolean, dark: Boolean): Markwon {
    val context = LocalContext.current
    return remember(context, isUser, dark) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * density).toInt().coerceAtLeast(1)
        val linkColor = if (dark) 0xFF60A5FA.toInt() else 0xFF2563EB.toInt()
        val inlineCodeBg = when {
            dark && isUser -> AndroidColor.rgb(0x13, 0x25, 0x42)
            dark -> AndroidColor.rgb(0x1F, 0x2C, 0x44)
            isUser -> AndroidColor.rgb(0xBF, 0xDB, 0xFE)
            else -> AndroidColor.rgb(0xEE, 0xF2, 0xF7)
        }
        val inlineCodeText = when {
            dark && isUser -> AndroidColor.rgb(0xBF, 0xDB, 0xFE)
            dark -> AndroidColor.rgb(0xE2, 0xE8, 0xF0)
            isUser -> AndroidColor.rgb(0x1E, 0x3A, 0x8A)
            else -> AndroidColor.rgb(0x0F, 0x17, 0x2A)
        }
        val tableBorder = if (dark) 0xFF2A3B58.toInt() else 0xFFE2E8F0.toInt()
        val tableHeaderBg = if (dark) 0xFF1C2A42.toInt() else 0xFFF1F5F9.toInt()
        val tableOddBg = if (dark) 0xFF131D31.toInt() else 0xFFFFFFFF.toInt()
        val tableEvenBg = if (dark) 0xFF162238.toInt() else 0xFFF8FAFC.toInt()
        val taskChecked = if (dark) 0xFF60A5FA.toInt() else 0xFF2563EB.toInt()
        val taskUnchecked = if (dark) 0xFF64748B.toInt() else 0xFF94A3B8.toInt()
        val taskTick = if (dark) 0xFF0B1220.toInt() else 0xFFFFFFFF.toInt()

        Markwon.builder(context)
            .usePlugin(TablePlugin.create { builder ->
                builder
                    .tableCellPadding(dp(8f))
                    .tableBorderWidth(dp(1f))
                    .tableBorderColor(tableBorder)
                    .tableHeaderRowBackgroundColor(tableHeaderBg)
                    .tableOddRowBackgroundColor(tableOddBg)
                    .tableEvenRowBackgroundColor(tableEvenBg)
            })
            .usePlugin(TaskListPlugin.create(taskChecked, taskUnchecked, taskTick))
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(LinkifyPlugin.create())
            .usePlugin(object : AbstractMarkwonPlugin() {
                override fun configureTheme(builder: MarkwonTheme.Builder) {
                    builder
                        .linkColor(linkColor)
                        .isLinkUnderlined(true)
                        .blockMargin(dp(10f))
                        .blockQuoteWidth(dp(3f))
                        .blockQuoteColor(if (dark) 0xFF60A5FA.toInt() else 0xFF93C5FD.toInt())
                        .listItemColor(linkColor)
                        .bulletWidth(dp(5f))
                        .bulletListItemStrokeWidth(dp(2f))
                        .codeTextColor(inlineCodeText)
                        .codeBackgroundColor(inlineCodeBg)
                        .codeTypeface(Typeface.MONOSPACE)
                        .codeBlockTextColor(if (dark) 0xFFE2E8F0.toInt() else 0xFF0F172A.toInt())
                        .codeBlockBackgroundColor(if (dark) 0xFF0D1526.toInt() else 0xFFF8FAFC.toInt())
                        .codeBlockTypeface(Typeface.MONOSPACE)
                        .codeBlockMargin(dp(10f))
                        .headingBreakHeight(0)
                        .headingTypeface(Typeface.DEFAULT_BOLD)
                        .headingTextSizeMultipliers(floatArrayOf(1.42f, 1.24f, 1.12f, 1.04f, 1.0f, 0.94f))
                        .thematicBreakColor(tableBorder)
                        .thematicBreakHeight(dp(1f))
                }

                override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
                    builder.syntaxHighlight { info, code -> highlightToSpanned(code, info ?: "", dark) }
                }
            })
            .build()
    }
}

@Composable
private fun ProseMarkdown(text: String, isUser: Boolean, modifier: Modifier = Modifier) {
    val dark = LocalDarkTheme.current
    val fontScale = LocalChatFontScale.current
    val markwon = rememberProseMarkwon(isUser, dark)
    val textColorInt = when {
        dark && isUser -> AndroidColor.rgb(0xE0, 0xED, 0xFF)
        dark -> AndroidColor.rgb(0xE2, 0xE8, 0xF0)
        isUser -> AndroidColor.rgb(0x1E, 0x3A, 0x8A)
        else -> AndroidColor.rgb(0x1E, 0x29, 0x3B)
    }
    val linkColorInt = if (dark) AndroidColor.rgb(0x60, 0xA5, 0xFA) else AndroidColor.rgb(0x25, 0x63, 0xEB)
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextView(ctx).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                setTextColor(textColorInt)
                setLinkTextColor(linkColorInt)
                setHighlightColor(AndroidColor.TRANSPARENT)
                textSize = 14.5f * fontScale
                setLineSpacing(0f, 1.34f)
                includeFontPadding = false
                linksClickable = true
                movementMethod = LinkMovementMethod.getInstance()
            }
        },
        update = { tv ->
            tv.setTextColor(textColorInt)
            tv.setLinkTextColor(linkColorInt)
            tv.textSize = 14.5f * fontScale
            if (tv.movementMethod == null) {
                tv.movementMethod = LinkMovementMethod.getInstance()
            }
            markwon.setMarkdown(tv, text)
        },
    )
}

private fun decodeDataUrlBytes(dataUrl: String): ByteArray? = try {
    val idx = dataUrl.indexOf("base64,")
    val b64 = if (idx >= 0) dataUrl.substring(idx + 7) else dataUrl
    android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
} catch (_: Exception) {
    null
}

fun decodeDataUrlBitmap(dataUrl: String): ImageBitmap? {
    val bytes = decodeDataUrlBytes(dataUrl) ?: return null
    return try {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        bmp.asImageBitmap()
    } catch (_: Exception) {
        null
    }
}

@Composable
fun RemoteBase64Image(url: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val bitmap by produceState<ImageBitmap?>(null, url) {
        value = withContext(Dispatchers.Default) { decodeDataUrlBitmap(url) }
    }
    val bmp = bitmap
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp, max = 240.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(SurfaceElevated)
            .clickable(enabled = bmp != null) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = "图片",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text("图片加载中…", fontSize = 12.sp, color = TextMuted)
        }
    }
}

@Composable
fun ImageViewerDialog(urls: List<String>, initialIndex: Int, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var index by remember { mutableIntStateOf(initialIndex.coerceIn(0, (urls.size - 1).coerceAtLeast(0))) }
    var scale by remember(index) { mutableFloatStateOf(1f) }
    var offsetX by remember(index) { mutableFloatStateOf(0f) }
    var offsetY by remember(index) { mutableFloatStateOf(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF2070D19)),
        ) {
            val currentUrl = urls.getOrNull(index) ?: ""
            val bitmap by produceState<ImageBitmap?>(null, currentUrl) {
                value = withContext(Dispatchers.Default) { decodeDataUrlBitmap(currentUrl) }
            }
            bitmap?.let {
                Image(
                    bitmap = it,
                    contentDescription = "大图预览",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(index) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (scale > 1.2f) {
                                        scale = 1f; offsetX = 0f; offsetY = 0f
                                    } else {
                                        scale = 2.5f
                                    }
                                },
                            )
                        }
                        .pointerInput(index) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 5f)
                                if (scale > 1f) { offsetX += pan.x; offsetY += pan.y } else { offsetX = 0f; offsetY = 0f }
                            }
                        }
                        .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offsetX, translationY = offsetY),
                )
            } ?: Text("加载中…", color = Color.White, modifier = Modifier.align(Alignment.Center))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = PillShape,
                    color = Color(0x66FFFFFF),
                    border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                ) {
                    Text(
                        "${index + 1} / ${urls.size}",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = {
                    try {
                        val bytes = decodeDataUrlBytes(currentUrl) ?: return@IconButton
                        val ext = if (currentUrl.contains("image/png")) "png" else "jpg"
                        val dir = File(context.cacheDir, "share").apply { mkdirs() }
                        val file = File(dir, "codex_img_${System.currentTimeMillis()}.$ext")
                        file.writeBytes(bytes)
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = if (ext == "png") "image/png" else "image/jpeg"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, "分享图片").apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    } catch (e: Exception) {
                        Toast.makeText(context, "分享失败：${e.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
                    }
                }) {
                    Icon(Icons.Filled.Share, contentDescription = "分享图片", tint = Color.White)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭", tint = Color.White)
                }
            }

            if (urls.size > 1) {
                if (index > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 10.dp)
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color(0x66000000))
                            .clickable { index-- },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.KeyboardArrowLeft, contentDescription = "上一张", tint = Color.White)
                    }
                }
                if (index < urls.lastIndex) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 10.dp)
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color(0x66000000))
                            .clickable { index++ },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.KeyboardArrowRight, contentDescription = "下一张", tint = Color.White)
                    }
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    urls.indices.forEach { i ->
                        Box(
                            modifier = Modifier
                                .size(if (i == index) 8.dp else 6.dp)
                                .background(
                                    if (i == index) Color.White else Color.White.copy(alpha = 0.4f),
                                    CircleShape,
                                )
                                .clickable { index = i },
                        )
                    }
                }
            } else {
                Text(
                    "双击或双指缩放查看细节",
                    fontSize = 11.5.sp,
                    color = Color.White.copy(alpha = 0.65f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 22.dp),
                )
            }
        }
    }
}
