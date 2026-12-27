package com.codex.remote.ui.components

import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.text.method.LinkMovementMethod
import android.widget.TextView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.codex.remote.markdown.MdSegment
import com.codex.remote.markdown.splitMarkdownSegments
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

/**
 * Renders markdown with full GFM support:
 * - prose (headings, bold/italic, lists, task lists, tables, blockquotes, inline code, links) via Markwon
 * - fenced code blocks as dedicated Compose cards with syntax highlighting + copy button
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
private fun rememberProseMarkwon(isUser: Boolean): Markwon {
    val context = LocalContext.current
    return remember(context, isUser) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * density).toInt().coerceAtLeast(1)
        val linkColor = 0xFF2563EB.toInt()
        val inlineCodeBg = if (isUser) AndroidColor.rgb(0xBF, 0xDB, 0xFE) else AndroidColor.rgb(0xEE, 0xF2, 0xF7)
        val inlineCodeText = if (isUser) AndroidColor.rgb(0x1E, 0x3A, 0x8A) else AndroidColor.rgb(0x0F, 0x17, 0x2A)

        Markwon.builder(context)
            .usePlugin(TablePlugin.create { builder ->
                builder
                    .tableCellPadding(dp(8f))
                    .tableBorderWidth(dp(1f))
                    .tableBorderColor(0xFFE2E8F0.toInt())
                    .tableHeaderRowBackgroundColor(0xFFF1F5F9.toInt())
                    .tableOddRowBackgroundColor(0xFFFFFFFF.toInt())
                    .tableEvenRowBackgroundColor(0xFFF8FAFC.toInt())
            })
            .usePlugin(TaskListPlugin.create(0xFF2563EB.toInt(), 0xFF94A3B8.toInt(), 0xFFFFFFFF.toInt()))
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(LinkifyPlugin.create())
            .usePlugin(object : AbstractMarkwonPlugin() {
                override fun configureTheme(builder: MarkwonTheme.Builder) {
                    builder
                        .linkColor(linkColor)
                        .isLinkUnderlined(true)
                        .blockMargin(dp(10f))
                        .blockQuoteWidth(dp(3f))
                        .blockQuoteColor(0xFF93C5FD.toInt())
                        .listItemColor(linkColor)
                        .bulletWidth(dp(5f))
                        .bulletListItemStrokeWidth(dp(2f))
                        .codeTextColor(inlineCodeText)
                        .codeBackgroundColor(inlineCodeBg)
                        .codeTypeface(Typeface.MONOSPACE)
                        .codeBlockTextColor(0xFF0F172A.toInt())
                        .codeBlockBackgroundColor(0xFFF8FAFC.toInt())
                        .codeBlockTypeface(Typeface.MONOSPACE)
                        .codeBlockMargin(dp(10f))
                        .headingBreakHeight(0)
                        .headingTypeface(Typeface.DEFAULT_BOLD)
                        .headingTextSizeMultipliers(floatArrayOf(1.42f, 1.24f, 1.12f, 1.04f, 1.0f, 0.94f))
                        .thematicBreakColor(0xFFE2E8F0.toInt())
                        .thematicBreakHeight(dp(1f))
                }

                override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
                    builder.syntaxHighlight { info, code -> highlightToSpanned(code, info ?: "") }
                }
            })
            .build()
    }
}

@Composable
private fun ProseMarkdown(text: String, isUser: Boolean, modifier: Modifier = Modifier) {
    val markwon = rememberProseMarkwon(isUser)
    val textColorInt = if (isUser) AndroidColor.rgb(0x1E, 0x3A, 0x8A) else AndroidColor.rgb(0x1E, 0x29, 0x3B)
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextView(ctx).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                setTextColor(textColorInt)
                setLinkTextColor(AndroidColor.rgb(0x25, 0x63, 0xEB))
                setHighlightColor(AndroidColor.TRANSPARENT)
                textSize = 14.5f
                setLineSpacing(0f, 1.32f)
                includeFontPadding = false
                linksClickable = true
                movementMethod = LinkMovementMethod.getInstance()
            }
        },
        update = { tv ->
            tv.setTextColor(textColorInt)
            if (tv.movementMethod == null) {
                tv.movementMethod = LinkMovementMethod.getInstance()
            }
            markwon.setMarkdown(tv, text)
        },
    )
}

fun decodeDataUrlBitmap(dataUrl: String): ImageBitmap? {
    return try {
        val idx = dataUrl.indexOf("base64,")
        val b64 = if (idx >= 0) dataUrl.substring(idx + 7) else dataUrl
        val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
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
            .background(Color(0xFFF8FAFC), RoundedCornerShape(10.dp))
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
            Text("图片加载中…", fontSize = 12.sp, color = Color(0xFF64748B))
        }
    }
}

@Composable
fun ImageViewerDialog(urls: List<String>, initialIndex: Int, onDismiss: () -> Unit) {
    var index by remember { mutableIntStateOf(initialIndex.coerceIn(0, (urls.size - 1).coerceAtLeast(0))) }
    var scale by remember(index) { mutableFloatStateOf(1f) }
    var offsetX by remember(index) { mutableFloatStateOf(0f) }
    var offsetY by remember(index) { mutableFloatStateOf(0f) }
    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xEE0F172A)),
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
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 5f)
                                if (scale > 1f) { offsetX += pan.x; offsetY += pan.y } else { offsetX = 0f; offsetY = 0f }
                            }
                        }
                        .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offsetX, translationY = offsetY),
                )
            } ?: Text("加载中…", color = Color.White, modifier = Modifier.align(Alignment.Center))

            Row(
                modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(top = 32.dp, start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${index + 1} / ${urls.size}", color = Color.White, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "关闭", tint = Color.White) }
            }
        }
    }
}
