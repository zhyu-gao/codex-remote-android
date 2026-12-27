package com.codex.remote.markdown

/**
 * A rendered markdown message is split into plain prose (rendered by Markwon)
 * and fenced code blocks (rendered as dedicated Compose cards with syntax highlighting).
 */
sealed class MdSegment {
    data class Prose(val text: String) : MdSegment()
    data class Code(val lang: String, val code: String) : MdSegment()
}

private val FENCE_OPEN = Regex("^ {0,3}(`{3,}|~{3,})\\s*([^\\s`]*).*$")
private val FENCE_CLOSE = Regex("^ {0,3}(`{3,}|~{3,})\\s*$")

fun splitMarkdownSegments(markdown: String): List<MdSegment> {
    if (markdown.isEmpty()) return emptyList()
    val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
    val lines = normalized.split("\n")
    val out = ArrayList<MdSegment>()
    val prose = StringBuilder()
    val code = StringBuilder()
    var inCode = false
    var fenceChar = '`'
    var fenceLen = 3
    var lang = ""

    fun flushProse() {
        if (prose.isNotEmpty()) {
            val text = prose.toString().trim('\n')
            if (text.isNotBlank()) out.add(MdSegment.Prose(text))
            prose.setLength(0)
        }
    }

    fun flushCode() {
        out.add(MdSegment.Code(lang, code.toString().trimEnd('\n')))
        code.setLength(0)
        lang = ""
        inCode = false
    }

    for (line in lines) {
        if (!inCode) {
            val m = FENCE_OPEN.matchEntire(line)
            if (m != null && (m.groupValues[1][0] == '`' || m.groupValues[1][0] == '~')) {
                val fence = m.groupValues[1]
                fenceChar = fence[0]
                fenceLen = fence.length
                lang = m.groupValues[2].trim().lowercase()
                flushProse()
                inCode = true
                code.setLength(0)
            } else {
                prose.append(line).append('\n')
            }
        } else {
            val c = FENCE_CLOSE.matchEntire(line)
            if (c != null && c.groupValues[1][0] == fenceChar && c.groupValues[1].length >= fenceLen) {
                flushCode()
            } else {
                code.append(line).append('\n')
            }
        }
    }
    if (inCode) {
        // Unclosed fence (common while streaming): render the remainder as a code block.
        flushCode()
    } else {
        flushProse()
    }
    return out
}
