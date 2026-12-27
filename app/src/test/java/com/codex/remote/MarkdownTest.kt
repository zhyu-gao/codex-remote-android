package com.codex.remote

import com.codex.remote.markdown.CodeTokenKind
import com.codex.remote.markdown.CodeTokenizer
import com.codex.remote.markdown.MdSegment
import com.codex.remote.markdown.splitMarkdownSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {

    @Test
    fun splitsProseAndFencedCode() {
        val md = "标题\n\n说明文字\n\n```kotlin\nfun main() {\n    println(\"hi\")\n}\n```\n\n结尾"
        val segs = splitMarkdownSegments(md)
        assertEquals(3, segs.size)
        assertTrue(segs[0] is MdSegment.Prose)
        val code = segs[1] as MdSegment.Code
        assertEquals("kotlin", code.lang)
        assertEquals("fun main() {\n    println(\"hi\")\n}", code.code)
        val tail = segs[2] as MdSegment.Prose
        assertEquals("结尾", tail.text)
    }

    @Test
    fun unclosedFenceRendersAsCode() {
        val md = "看看这段：\n```json\n{\"a\": 1}"
        val segs = splitMarkdownSegments(md)
        assertEquals(2, segs.size)
        val code = segs[1] as MdSegment.Code
        assertEquals("json", code.lang)
        assertEquals("{\"a\": 1}", code.code)
    }

    @Test
    fun supportsTildeAndLongFences() {
        val md = "`````text\n```\ninner\n```\n`````"
        val segs = splitMarkdownSegments(md)
        assertEquals(1, segs.size)
        val code = segs[0] as MdSegment.Code
        assertEquals("text", code.lang)
        assertEquals("```\ninner\n```", code.code)

        val tilde = "~~~python\nprint(1)\n~~~"
        val t = splitMarkdownSegments(tilde)
        assertEquals(1, t.size)
        assertEquals("python", (t[0] as MdSegment.Code).lang)
    }

    @Test
    fun languageIsNormalized() {
        val segs = splitMarkdownSegments("```Kotlin\nval a = 1\n```")
        assertEquals("kotlin", (segs[0] as MdSegment.Code).lang)
    }

    @Test
    fun tokenizesKotlinBasic() {
        val code = "fun main() {\n    val x = \"hi\" // greet\n    return 1\n}"
        val tokens = CodeTokenizer.tokenize(code, "kotlin")
        val kindsAt = { from: Int, to: Int -> tokens.filter { it.start >= from && it.end <= to }.map { it.kind } }

        assertTrue(tokens.any { it.kind == CodeTokenKind.KEYWORD && code.substring(it.start, it.end) == "fun" })
        assertTrue(tokens.any { it.kind == CodeTokenKind.FUNCTION && code.substring(it.start, it.end) == "main" })
        assertTrue(tokens.any { it.kind == CodeTokenKind.KEYWORD && code.substring(it.start, it.end) == "val" })
        assertTrue(tokens.any { it.kind == CodeTokenKind.STRING && code.substring(it.start, it.end) == "\"hi\"" })
        assertTrue(tokens.any { it.kind == CodeTokenKind.COMMENT && code.substring(it.start, it.end).startsWith("//") })
        assertTrue(tokens.any { it.kind == CodeTokenKind.NUMBER && code.substring(it.start, it.end) == "1" })
        assertTrue(kindsAt(0, code.length).isNotEmpty())
    }

    @Test
    fun tokenizesJsonKeysAndValues() {
        val code = "{\"key\": \"value\", \"n\": 12, \"ok\": true}"
        val tokens = CodeTokenizer.tokenize(code, "json")
        val key = tokens.first { code.substring(it.start, it.end) == "\"key\"" }
        assertEquals(CodeTokenKind.KEYWORD, key.kind)
        val value = tokens.first { code.substring(it.start, it.end) == "\"value\"" }
        assertEquals(CodeTokenKind.STRING, value.kind)
        assertTrue(tokens.any { it.kind == CodeTokenKind.NUMBER && code.substring(it.start, it.end) == "12" })
        assertTrue(tokens.any { it.kind == CodeTokenKind.KEYWORD && code.substring(it.start, it.end) == "true" })
    }

    @Test
    fun tokenizesMarkupTagsAttributes() {
        val code = "<!-- c -->\n<div class=\"a\">hi</div>"
        val tokens = CodeTokenizer.tokenize(code, "html")
        assertTrue(tokens.any { it.kind == CodeTokenKind.COMMENT })
        assertTrue(tokens.any { it.kind == CodeTokenKind.TAG && code.substring(it.start, it.end) == "div" })
        assertTrue(tokens.any { it.kind == CodeTokenKind.ATTR && code.substring(it.start, it.end) == "class" })
        assertTrue(tokens.any { it.kind == CodeTokenKind.STRING && code.substring(it.start, it.end) == "\"a\"" })
    }

    @Test
    fun plainLanguageReturnsNoTokensAndNeverThrows() {
        assertTrue(CodeTokenizer.tokenize("anything ```", "text").isEmpty())
        // Huge / weird input should not throw
        val weird = "".padEnd(2000, '"') + "/*" + "\\"
        assertFalse(CodeTokenizer.tokenize(weird, "kotlin").size < 0)
        assertTrue(CodeTokenizer.normalizeLang("TS") == "typescript")
        assertTrue(CodeTokenizer.normalizeLang("yml") == "yaml")
    }
}
