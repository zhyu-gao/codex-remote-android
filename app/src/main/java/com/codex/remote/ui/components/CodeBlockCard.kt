package com.codex.remote.ui.components

import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codex.remote.markdown.CodeTokenizer
import com.codex.remote.ui.theme.*
import kotlinx.coroutines.delay

private const val COLLAPSE_THRESHOLD_LINES = 22
private const val COLLAPSED_PREVIEW_LINES = 14

private fun languageLabel(normalized: String): String = when (normalized) {
    "text" -> "CODE"
    "kotlin" -> "Kotlin"
    "java" -> "Java"
    "javascript" -> "JavaScript"
    "typescript" -> "TypeScript"
    "python" -> "Python"
    "shell" -> "Shell"
    "json" -> "JSON"
    "go" -> "Go"
    "rust" -> "Rust"
    "sql" -> "SQL"
    "yaml" -> "YAML"
    "toml" -> "TOML"
    "diff" -> "Diff"
    "markup" -> "HTML / XML"
    "cpp" -> "C / C++"
    "csharp" -> "C#"
    "css" -> "CSS"
    "groovy" -> "Groovy"
    "ruby" -> "Ruby"
    else -> normalized.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
}

private fun languageDotColor(normalized: String): Color = when (normalized) {
    "kotlin" -> Color(0xFF7F52FF)
    "java" -> Color(0xFFE76F00)
    "javascript" -> Color(0xFFEAB308)
    "typescript" -> Color(0xFF3178C6)
    "python" -> Color(0xFF3776AB)
    "shell" -> Color(0xFF16A34A)
    "go" -> Color(0xFF00ADD8)
    "rust" -> Color(0xFFB7410E)
    "sql" -> Color(0xFFE11D48)
    "markup" -> Color(0xFFE34F26)
    "yaml" -> Color(0xFFCB171E)
    "cpp" -> Color(0xFF00599C)
    "csharp" -> Color(0xFF68217A)
    "json" -> Color(0xFF64748B)
    "diff" -> Color(0xFF16A34A)
    "css" -> Color(0xFF2563EB)
    else -> Color(0xFF64748B)
}

@Composable
fun CodeBlockCard(
    lang: String,
    code: String,
    isUser: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val dark = LocalDarkTheme.current
    val fontScale = LocalChatFontScale.current
    val normalized = remember(lang) { CodeTokenizer.normalizeLang(lang) }
    val label = remember(normalized) { languageLabel(normalized) }
    val dot = remember(normalized) { languageDotColor(normalized) }

    val lines = remember(code) { code.lines() }
    val lineCount = lines.size
    val isDiff = normalized == "diff"
    val canCollapse = lineCount > COLLAPSE_THRESHOLD_LINES
    var expanded by remember(code) { mutableStateOf(!canCollapse) }
    var wrapLines by remember { mutableStateOf(false) }
    var showLineNumbers by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }

    val displayedCode = remember(code, expanded, canCollapse) {
        if (!canCollapse || expanded) code
        else lines.take(COLLAPSED_PREVIEW_LINES).joinToString("\n")
    }
    val annotated = remember(displayedCode, lang, dark) { highlightToAnnotated(displayedCode, lang, dark) }

    val bg = if (isUser) CodeUserBg else CodeCardBg
    val headerBg = if (isUser) CodeUserHeaderBg else CodeCardHeaderBg
    val border = if (isUser) CodeUserBorder else CodeCardBorder
    val codeText = CodeCardText

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = modifier.fillMaxWidth().animateContentSize(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg)
                    .padding(start = 11.dp, end = 7.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).background(dot, CircleShape))
                Spacer(Modifier.width(7.dp))
                Text(
                    label,
                    fontSize = 11.sp,
                    color = if (dark) Color(0xFFCBD5E1) else Color(0xFF475569),
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.2.sp,
                )
                if (lineCount > 1) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "$lineCount 行",
                        fontSize = 10.sp,
                        color = TextMuted,
                    )
                }
                Spacer(Modifier.weight(1f))
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = if (showLineNumbers) StatusBlueBg else Color.Transparent,
                    border = BorderStroke(1.dp, if (showLineNumbers) StatusBlueBorder else border),
                    modifier = Modifier.clickable { showLineNumbers = !showLineNumbers },
                ) {
                    Text(
                        "行号",
                        fontSize = 10.sp,
                        color = if (showLineNumbers) PrimaryBlue else TextMuted,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
                Spacer(Modifier.width(5.dp))
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = if (wrapLines) StatusBlueBg else Color.Transparent,
                    border = BorderStroke(1.dp, if (wrapLines) StatusBlueBorder else border),
                    modifier = Modifier.clickable { wrapLines = !wrapLines },
                ) {
                    Text(
                        if (wrapLines) "横滚" else "换行",
                        fontSize = 10.sp,
                        color = if (wrapLines) PrimaryBlue else TextMuted,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
                Spacer(Modifier.width(5.dp))
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = if (copied) StatusGreenBg else CardWhite,
                    border = BorderStroke(1.dp, if (copied) StatusGreenText.copy(alpha = 0.4f) else StatusBlueBorder),
                    modifier = Modifier.clickable {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                        Toast.makeText(context, "代码已复制", Toast.LENGTH_SHORT).show()
                    },
                ) {
                    Text(
                        if (copied) "已复制 ✓" else "复制",
                        fontSize = 10.5.sp,
                        color = if (copied) StatusGreenText else PrimaryBlue,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            HorizontalDivider(thickness = 1.dp, color = border)
            val displayedLines = remember(displayedCode) { displayedCode.lines() }
            val lineAnnotated = remember(annotated, displayedCode, showLineNumbers, isDiff) {
                if (!showLineNumbers || isDiff) emptyList()
                else {
                    val out = ArrayList<AnnotatedString>(displayedLines.size)
                    var offset = 0
                    for (line in displayedLines) {
                        val end = (offset + line.length).coerceAtMost(annotated.length)
                        out.add(if (offset <= end) annotated.subSequence(offset, end) else AnnotatedString(line))
                        offset = (end + 1).coerceAtMost(annotated.length)
                    }
                    out
                }
            }
            val gutterChars = remember(lineCount) { lineCount.toString().length.coerceAtLeast(2) }
            val gutterWidth = (gutterChars * 8 + 10).dp

            if (!isDiff && !showLineNumbers) {
                val contentModifier = if (wrapLines) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                }
                Box(modifier = contentModifier) {
                    SelectionContainer {
                        Text(
                            text = annotated,
                            color = codeText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = (12.4f * fontScale).sp,
                            lineHeight = (18.8f * fontScale).sp,
                            softWrap = wrapLines,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val minW = maxWidth
                    val scrollMod = if (wrapLines) Modifier.fillMaxWidth()
                    else Modifier.horizontalScroll(rememberScrollState()).widthIn(min = minW)
                    SelectionContainer {
                        Column(modifier = scrollMod.padding(vertical = 8.dp)) {
                            displayedLines.forEachIndexed { idx, rawLine ->
                                val diffStyle = if (isDiff) diffLineStyle(rawLine, dark, codeText) else null
                                val rowBg = diffStyle?.bg ?: Color.Transparent
                                val rowFg = diffStyle?.fg ?: codeText
                                Row(
                                    modifier = (if (wrapLines) Modifier.fillMaxWidth() else Modifier.widthIn(min = minW))
                                        .background(rowBg)
                                        .padding(horizontal = 10.dp, vertical = 0.5.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    if (showLineNumbers) {
                                        DisableSelection {
                                            Text(
                                                text = (idx + 1).toString(),
                                                color = TextMuted.copy(alpha = 0.72f),
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = (11f * fontScale).sp,
                                                lineHeight = (18.8f * fontScale).sp,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                                modifier = Modifier.width(gutterWidth).padding(end = 8.dp),
                                            )
                                        }
                                    }
                                    if (isDiff) {
                                        Text(
                                            text = rawLine.ifEmpty { " " },
                                            color = rowFg,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = (12.2f * fontScale).sp,
                                            lineHeight = (18.8f * fontScale).sp,
                                            softWrap = wrapLines,
                                        )
                                    } else {
                                        Text(
                                            text = lineAnnotated.getOrNull(idx) ?: AnnotatedString(rawLine),
                                            color = codeText,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = (12.4f * fontScale).sp,
                                            lineHeight = (18.8f * fontScale).sp,
                                            softWrap = wrapLines,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (canCollapse) {
                HorizontalDivider(thickness = 0.5.dp, color = border)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(headerBg.copy(alpha = 0.72f))
                        .clickable { expanded = !expanded }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (expanded) "收起代码 ▲" else "展开剩余 ${lineCount - COLLAPSED_PREVIEW_LINES} 行 ▼",
                        fontSize = 11.sp,
                        color = PrimaryBlue,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}
