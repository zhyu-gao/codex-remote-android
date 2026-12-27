package com.codex.remote.ui.components

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
    val normalized = remember(lang) { CodeTokenizer.normalizeLang(lang) }
    val label = remember(normalized) { languageLabel(normalized) }
    val dot = remember(normalized) { languageDotColor(normalized) }
    val annotated = remember(code, lang) { highlightToAnnotated(code, lang) }

    val bg = if (isUser) Color(0xFFFFFFFF) else Color(0xFFF8FAFC)
    val headerBg = if (isUser) Color(0xFFEFF6FF) else Color(0xFFF1F5F9)
    val border = if (isUser) Color(0xFFBFDBFE) else Color(0xFFE2E8F0)
    val codeText = Color(0xFF1E293B)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().background(headerBg).padding(start = 11.dp, end = 6.dp, top = 4.dp, bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).background(dot, CircleShape))
                Spacer(Modifier.width(7.dp))
                Text(label, fontSize = 11.sp, color = Color(0xFF475569), fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp)
                Spacer(Modifier.weight(1f))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, Color(0xFFDBEAFE)),
                    modifier = Modifier.clickable {
                        clipboard.setText(AnnotatedString(code))
                        Toast.makeText(context, "代码已复制", Toast.LENGTH_SHORT).show()
                    },
                ) {
                    Text("复制代码", fontSize = 10.5.sp, color = Color(0xFF2563EB), fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                }
            }
            HorizontalDivider(thickness = 1.dp, color = border)
            Box(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                SelectionContainer {
                    Text(
                        text = annotated,
                        color = codeText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.6.sp,
                        lineHeight = 19.sp,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}
