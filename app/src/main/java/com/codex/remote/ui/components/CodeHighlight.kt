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

internal fun codeTokenColor(kind: CodeTokenKind): Color = when (kind) {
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

private fun codeTokenColorInt(kind: CodeTokenKind): Int = when (kind) {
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

/** Builds a Compose AnnotatedString with syntax colors for code block cards. */
fun highlightToAnnotated(code: String, lang: String): AnnotatedString {
    val tokens = CodeTokenizer.tokenize(code, lang)
    if (tokens.isEmpty()) return AnnotatedString(code)
    return buildAnnotatedString {
        var pos = 0
        for (t in tokens) {
            if (t.start < pos || t.end <= t.start || t.end > code.length) continue
            if (t.start > pos) append(code.substring(pos, t.start))
            withStyle(SpanStyle(color = codeTokenColor(t.kind))) {
                append(code.substring(t.start, t.end))
            }
            pos = t.end
        }
        if (pos < code.length) append(code.substring(pos))
    }
}

/** Builds an Android Spanned with syntax colors, used by Markwon's SyntaxHighlight hook. */
fun highlightToSpanned(code: String, lang: String): CharSequence {
    val tokens = CodeTokenizer.tokenize(code, lang)
    if (tokens.isEmpty()) return code
    val sb = SpannableStringBuilder(code)
    for (t in tokens) {
        if (t.start < 0 || t.end > code.length || t.start >= t.end) continue
        sb.setSpan(
            ForegroundColorSpan(codeTokenColorInt(t.kind)),
            t.start,
            t.end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
    return sb
}
