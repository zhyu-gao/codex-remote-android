package com.codex.remote.ui.components

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.codex.remote.markdown.CodeTokenKind
import com.codex.remote.markdown.CodeTokenizer

internal fun codeTokenColor(kind: CodeTokenKind, dark: Boolean = false): Color = if (dark) {
    when (kind) {
        CodeTokenKind.KEYWORD -> Color(0xFFFF7B72)
        CodeTokenKind.STRING -> Color(0xFFA5D6FF)
        CodeTokenKind.NUMBER -> Color(0xFF79C0FF)
        CodeTokenKind.COMMENT -> Color(0xFF8B949E)
        CodeTokenKind.FUNCTION -> Color(0xFFD2A8FF)
        CodeTokenKind.TYPE -> Color(0xFFFFA657)
        CodeTokenKind.ANNOTATION -> Color(0xFFFCD34D)
        CodeTokenKind.TAG -> Color(0xFF7EE787)
        CodeTokenKind.ATTR -> Color(0xFF79C0FF)
    }
} else {
    when (kind) {
        CodeTokenKind.KEYWORD -> Color(0xFFCF222E)
        CodeTokenKind.STRING -> Color(0xFF0A3069)
        CodeTokenKind.NUMBER -> Color(0xFF0550AE)
        CodeTokenKind.COMMENT -> Color(0xFF6E7781)
        CodeTokenKind.FUNCTION -> Color(0xFF8250DF)
        CodeTokenKind.TYPE -> Color(0xFF953800)
        CodeTokenKind.ANNOTATION -> Color(0xFFB45309)
        CodeTokenKind.TAG -> Color(0xFF116329)
        CodeTokenKind.ATTR -> Color(0xFF0550AE)
    }
}

private fun codeTokenColorInt(kind: CodeTokenKind, dark: Boolean = false): Int = if (dark) {
    when (kind) {
        CodeTokenKind.KEYWORD -> 0xFFFF7B72.toInt()
        CodeTokenKind.STRING -> 0xFFA5D6FF.toInt()
        CodeTokenKind.NUMBER -> 0xFF79C0FF.toInt()
        CodeTokenKind.COMMENT -> 0xFF8B949E.toInt()
        CodeTokenKind.FUNCTION -> 0xFFD2A8FF.toInt()
        CodeTokenKind.TYPE -> 0xFFFFA657.toInt()
        CodeTokenKind.ANNOTATION -> 0xFFFCD34D.toInt()
        CodeTokenKind.TAG -> 0xFF7EE787.toInt()
        CodeTokenKind.ATTR -> 0xFF79C0FF.toInt()
    }
} else {
    when (kind) {
        CodeTokenKind.KEYWORD -> 0xFFCF222E.toInt()
        CodeTokenKind.STRING -> 0xFF0A3069.toInt()
        CodeTokenKind.NUMBER -> 0xFF0550AE.toInt()
        CodeTokenKind.COMMENT -> 0xFF6E7781.toInt()
        CodeTokenKind.FUNCTION -> 0xFF8250DF.toInt()
        CodeTokenKind.TYPE -> 0xFF953800.toInt()
        CodeTokenKind.ANNOTATION -> 0xFFB45309.toInt()
        CodeTokenKind.TAG -> 0xFF116329.toInt()
        CodeTokenKind.ATTR -> 0xFF0550AE.toInt()
    }
}

/** Builds a Compose AnnotatedString with syntax colors for code block cards. */
fun highlightToAnnotated(code: String, lang: String, dark: Boolean = false): AnnotatedString {
    val tokens = CodeTokenizer.tokenize(code, lang)
    if (tokens.isEmpty()) return AnnotatedString(code)
    return buildAnnotatedString {
        var pos = 0
        for (t in tokens) {
            if (t.start < pos || t.end <= t.start || t.end > code.length) continue
            if (t.start > pos) append(code.substring(pos, t.start))
            withStyle(SpanStyle(color = codeTokenColor(t.kind, dark))) {
                append(code.substring(t.start, t.end))
            }
            pos = t.end
        }
        if (pos < code.length) append(code.substring(pos))
    }
}

/** Builds an Android Spanned with syntax colors, used by Markwon's SyntaxHighlight hook. */
fun highlightToSpanned(code: String, lang: String, dark: Boolean = false): CharSequence {
    val tokens = CodeTokenizer.tokenize(code, lang)
    if (tokens.isEmpty()) return code
    val sb = SpannableStringBuilder(code)
    for (t in tokens) {
        if (t.start < 0 || t.end > code.length || t.start >= t.end) continue
        sb.setSpan(
            ForegroundColorSpan(codeTokenColorInt(t.kind, dark)),
            t.start,
            t.end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
    return sb
}

internal data class DiffLineStyle(val bg: Color, val fg: Color)

internal fun diffLineStyle(line: String, dark: Boolean, defaultFg: Color): DiffLineStyle = when {
    line.startsWith("+++") || line.startsWith("---") || line.startsWith("diff ") || line.startsWith("index ") ->
        DiffLineStyle(
            bg = if (dark) Color(0xFF1E293B) else Color(0xFFF1F5F9),
            fg = if (dark) Color(0xFFCBD5E1) else Color(0xFF334155),
        )
    line.startsWith("@@") ->
        DiffLineStyle(
            bg = if (dark) Color(0xFF172554) else Color(0xFFEFF6FF),
            fg = if (dark) Color(0xFF93C5FD) else Color(0xFF1D4ED8),
        )
    line.startsWith("+") ->
        DiffLineStyle(
            bg = if (dark) Color(0xFF103320) else Color(0xFFEAFBEF),
            fg = if (dark) Color(0xFF86EFAC) else Color(0xFF166534),
        )
    line.startsWith("-") ->
        DiffLineStyle(
            bg = if (dark) Color(0xFF3D161A) else Color(0xFFFFEBE9),
            fg = if (dark) Color(0xFFFCA5A5) else Color(0xFF991B1B),
        )
    else -> DiffLineStyle(bg = Color.Transparent, fg = defaultFg)
}
