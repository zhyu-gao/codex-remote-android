package com.codex.remote.markdown

enum class CodeTokenKind { KEYWORD, STRING, NUMBER, COMMENT, FUNCTION, TYPE, ANNOTATION, TAG, ATTR }

data class CodeToken(val start: Int, val end: Int, val kind: CodeTokenKind)

/**
 * Lightweight, dependency-free syntax tokenizer used for code blocks.
 * It never throws; worst case it returns an empty token list (plain text).
 */
object CodeTokenizer {

    fun normalizeLang(raw: String): String {
        val l = raw.trim().lowercase().substringBefore(',').substringBefore(' ').trim()
        return when (l) {
            "", "text", "txt", "plain", "plaintext", "console", "output", "log" -> "text"
            "kt", "kts", "kotlin" -> "kotlin"
            "java" -> "java"
            "js", "jsx", "javascript", "mjs", "cjs" -> "javascript"
            "ts", "tsx", "typescript" -> "typescript"
            "py", "python", "python3" -> "python"
            "sh", "bash", "zsh", "shell", "fish" -> "shell"
            "json", "jsonc", "json5" -> "json"
            "go", "golang" -> "go"
            "rs", "rust" -> "rust"
            "sql", "mysql", "postgresql", "postgres", "sqlite" -> "sql"
            "yml", "yaml" -> "yaml"
            "xml", "html", "htm", "xhtml", "svg", "vue" -> "markup"
            "c", "h", "cpp", "cc", "cxx", "hpp", "c++" -> "cpp"
            "cs", "csharp", "c#" -> "csharp"
            "css", "scss", "less" -> "css"
            "gradle", "groovy" -> "groovy"
            "ruby", "rb" -> "ruby"
            "toml", "ini", "conf" -> "toml"
            "diff", "patch", "udiff" -> "diff"
            else -> l
        }
    }

    fun tokenize(code: String, rawLang: String): List<CodeToken> {
        if (code.isEmpty()) return emptyList()
        val lang = normalizeLang(rawLang)
        if (lang == "text") return emptyList()
        if (lang == "markup") return tokenizeMarkup(code)

        val tokens = ArrayList<CodeToken>()
        val n = code.length
        val keywords = keywordsFor(lang)
        val lineComment = lineCommentFor(lang)
        val blockComment = blockCommentFor(lang)
        val isJson = lang == "json"
        val isYaml = lang == "yaml" || lang == "toml"
        val isShell = lang == "shell"
        val typeCase = lang == "kotlin" || lang == "java" || lang == "python" || lang == "typescript" ||
            lang == "javascript" || lang == "cpp" || lang == "csharp" || lang == "rust" || lang == "groovy" || lang == "ruby"
        val allowsAnnotation = lang == "kotlin" || lang == "java" || lang == "typescript"
        var i = 0

        fun isIdentStart(c: Char) = c.isLetter() || c == '_' || c == '$'
        fun isIdentPart(c: Char) = c.isLetterOrDigit() || c == '_' || c == '$'

        while (i < n) {
            val c = code[i]
            if (c.isWhitespace()) { i++; continue }

            // block comment /* ... */
            if (blockComment && c == '/' && i + 1 < n && code[i + 1] == '*') {
                val end = code.indexOf("*/", i + 2)
                val j = if (end < 0) n else end + 2
                tokens.add(CodeToken(i, j, CodeTokenKind.COMMENT)); i = j; continue
            }
            // line comment
            if (lineComment.isNotEmpty() && code.startsWith(lineComment, i)) {
                if (lineComment == "#" && i > 0 && !code[i - 1].isWhitespace()) {
                    i++; continue
                }
                var j = code.indexOf('\n', i)
                if (j < 0) j = n
                tokens.add(CodeToken(i, j, CodeTokenKind.COMMENT)); i = j; continue
            }
            // annotation @Name
            if (c == '@' && allowsAnnotation && i + 1 < n && isIdentStart(code[i + 1])) {
                var j = i + 2
                while (j < n && isIdentPart(code[j])) j++
                tokens.add(CodeToken(i, j, CodeTokenKind.ANNOTATION)); i = j; continue
            }
            // triple quoted strings
            if ((c == '"' || c == '\'') && i + 2 < n && code[i + 1] == c && code[i + 2] == c) {
                val close = code.indexOf("$c$c$c", i + 3)
                val j = if (close < 0) n else close + 3
                tokens.add(CodeToken(i, j, CodeTokenKind.STRING)); i = j; continue
            }
            // single line strings
            if (c == '"' || c == '\'' || (c == '`' && (lang == "javascript" || lang == "typescript" || isShell))) {
                val quote = c
                var j = i + 1
                while (j < n) {
                    val ch = code[j]
                    if (ch == '\\' && quote != '`' && !isShell) { j += 2; continue }
                    if (ch == quote) { j++; break }
                    if (ch == '\n' && quote != '`') break
                    j++
                }
                if (j > n) j = n
                var kind = CodeTokenKind.STRING
                if (isJson) {
                    var k = j
                    while (k < n && code[k].isWhitespace()) k++
                    if (k < n && code[k] == ':') kind = CodeTokenKind.KEYWORD
                }
                tokens.add(CodeToken(i, j, kind)); i = j; continue
            }
            // numbers
            if (c.isDigit() || (c == '.' && i + 1 < n && code[i + 1].isDigit() && !isShell)) {
                var j = i
                if (c == '0' && i + 1 < n && (code[i + 1] == 'x' || code[i + 1] == 'X')) {
                    j = i + 2
                    while (j < n && (code[j].isDigit() || code[j].lowercaseChar() in 'a'..'f' || code[j] == '_')) j++
                } else {
                    while (j < n && (code[j].isDigit() || code[j] == '_')) j++
                    if (j < n && code[j] == '.' && j + 1 < n && code[j + 1].isDigit()) {
                        j++
                        while (j < n && (code[j].isDigit() || code[j] == '_')) j++
                    }
                    if (j < n && (code[j] == 'e' || code[j] == 'E')) {
                        var k = j + 1
                        if (k < n && (code[k] == '+' || code[k] == '-')) k++
                        if (k < n && code[k].isDigit()) {
                            j = k
                            while (j < n && code[j].isDigit()) j++
                        }
                    }
                    if (j < n && code[j].lowercaseChar() in "flud") {
                        val nxt = if (j + 1 < n) code[j + 1] else ' '
                        if (!isIdentPart(nxt)) j++
                    }
                }
                tokens.add(CodeToken(i, j, CodeTokenKind.NUMBER)); i = j; continue
            }
            // identifiers / keywords / types / function calls
            if (isIdentStart(c)) {
                var j = i + 1
                while (j < n && isIdentPart(code[j])) j++
                val word = code.substring(i, j)
                var kind: CodeTokenKind? = null
                if (keywords.contains(word)) {
                    kind = CodeTokenKind.KEYWORD
                } else if (isYaml) {
                    var k = j
                    while (k < n && (code[k] == ' ' || code[k] == '\t')) k++
                    if (k < n && code[k] == ':') kind = CodeTokenKind.KEYWORD
                } else if (typeCase && word.length > 1 && word[0].isUpperCase()) {
                    kind = CodeTokenKind.TYPE
                } else {
                    var k = j
                    while (k < n && (code[k] == ' ' || code[k] == '\t')) k++
                    if (k < n && code[k] == '(') kind = CodeTokenKind.FUNCTION
                }
                if (kind != null) tokens.add(CodeToken(i, j, kind))
                i = j; continue
            }
            i++
        }
        return tokens
    }

    private fun tokenizeMarkup(code: String): List<CodeToken> {
        val tokens = ArrayList<CodeToken>()
        val n = code.length
        var i = 0
        while (i < n) {
            if (code.startsWith("<!--", i)) {
                val end = code.indexOf("-->", i + 4)
                val j = if (end < 0) n else end + 3
                tokens.add(CodeToken(i, j, CodeTokenKind.COMMENT)); i = j; continue
            }
            if (code[i] == '<') {
                var j = i + 1
                if (j < n && (code[j] == '/' || code[j] == '!' || code[j] == '?')) j++
                val nameStart = j
                while (j < n && (code[j].isLetterOrDigit() || code[j] == '-' || code[j] == ':' || code[j] == '_')) j++
                if (j > nameStart) tokens.add(CodeToken(nameStart, j, CodeTokenKind.TAG))
                while (j < n && code[j] != '>') {
                    val ch = code[j]
                    if (ch == '"' || ch == '\'') {
                        var k = j + 1
                        while (k < n && code[k] != ch) {
                            if (code[k] == '\\') k++
                            k++
                        }
                        if (k < n) k++
                        tokens.add(CodeToken(j, minOf(k, n), CodeTokenKind.STRING)); j = k; continue
                    }
                    if (ch.isLetter() || ch == '_' || ch == '@' || ch == ':') {
                        var k = j
                        while (k < n && (code[k].isLetterOrDigit() || code[k] == '_' || code[k] == '-' || code[k] == ':' || code[k] == '.')) k++
                        var p = k
                        while (p < n && code[p].isWhitespace()) p++
                        if (p < n && code[p] == '=') tokens.add(CodeToken(j, k, CodeTokenKind.ATTR))
                        j = k; continue
                    }
                    j++
                }
                i = minOf(j + 1, n); continue
            }
            if (code[i] == '&') {
                val end = code.indexOf(';', i + 1)
                if (end > i && end - i <= 9) {
                    tokens.add(CodeToken(i, end + 1, CodeTokenKind.NUMBER)); i = end + 1; continue
                }
            }
            i++
        }
        return tokens
    }

    private fun lineCommentFor(lang: String): String = when (lang) {
        "python", "shell", "yaml", "toml", "ruby", "groovy" -> "#"
        "sql" -> "--"
        "css" -> ""
        "json" -> ""
        else -> "//"
    }

    private fun blockCommentFor(lang: String): Boolean = when (lang) {
        "python", "shell", "yaml", "toml", "ruby", "groovy", "sql", "json", "css" -> false
        else -> true
    }

    private val C_LIKE = setOf(
        "if", "else", "for", "while", "do", "switch", "case", "default", "break", "continue", "return",
        "try", "catch", "finally", "throw", "new", "delete", "class", "interface", "extends", "implements",
        "public", "private", "protected", "static", "final", "abstract", "this", "super", "null", "true", "false",
        "void", "enum", "package", "import", "instanceof", "assert"
    )

    private val KOTLIN_KEYWORDS = setOf(
        "package", "import", "class", "interface", "object", "fun", "val", "var", "if", "else", "when",
        "for", "while", "do", "return", "break", "continue", "in", "is", "as", "try", "catch", "finally",
        "throw", "null", "true", "false", "this", "super", "override", "open", "private", "public", "protected",
        "internal", "abstract", "sealed", "data", "enum", "companion", "const", "suspend", "inline", "lateinit",
        "by", "where", "typealias", "init", "constructor", "get", "set", "out", "vararg", "reified", "crossinline",
        "noinline", "operator", "infix", "tailrec", "external", "annotation", "expect", "actual", "value", "it"
    )

    private val JAVA_KEYWORDS = C_LIKE + setOf(
        "boolean", "byte", "char", "double", "float", "int", "long", "short", "new", "static", "synchronized",
        "volatile", "transient", "native", "strictfp", "goto", "throws", "var", "record", "sealed", "permits", "yield"
    )

    private val JS_KEYWORDS = setOf(
        "var", "let", "const", "function", "return", "if", "else", "for", "while", "do", "switch", "case",
        "default", "break", "continue", "new", "delete", "typeof", "instanceof", "in", "of", "class", "extends",
        "super", "this", "import", "export", "from", "default", "async", "await", "try", "catch", "finally",
        "throw", "yield", "static", "get", "set", "null", "undefined", "true", "false", "interface", "type",
        "enum", "implements", "public", "private", "protected", "readonly", "as", "namespace", "declare", "abstract",
        "keyof", "infer", "is", "never", "unknown", "any", "string", "number", "boolean", "void", "symbol", "bigint", "object"
    )

    private val PYTHON_KEYWORDS = setOf(
        "def", "class", "return", "if", "elif", "else", "for", "while", "in", "not", "and", "or", "is", "None",
        "True", "False", "import", "from", "as", "with", "try", "except", "finally", "raise", "lambda", "yield",
        "async", "await", "pass", "break", "continue", "global", "nonlocal", "assert", "del", "self", "match", "case"
    )

    private val GO_KEYWORDS = setOf(
        "package", "import", "func", "var", "const", "type", "struct", "interface", "map", "chan", "go", "defer",
        "return", "if", "else", "for", "range", "switch", "case", "default", "break", "continue", "fallthrough",
        "select", "nil", "true", "false", "iota", "make", "new", "len", "cap", "append", "copy", "delete", "panic",
        "recover", "error", "string", "int", "int8", "int16", "int32", "int64", "uint", "uint8", "uint16",
        "uint32", "uint64", "float32", "float64", "bool", "byte", "rune", "any"
    )

    private val RUST_KEYWORDS = setOf(
        "fn", "let", "mut", "const", "static", "struct", "enum", "trait", "impl", "pub", "use", "mod", "crate",
        "super", "self", "Self", "if", "else", "match", "for", "while", "loop", "in", "return", "break", "continue",
        "as", "where", "type", "unsafe", "async", "await", "move", "ref", "dyn", "true", "false", "i32", "i64",
        "u32", "u64", "f32", "f64", "usize", "isize", "bool", "str", "String", "Vec", "Option", "Result", "Some", "None", "Ok", "Err", "Box"
    )

    private val SHELL_KEYWORDS = setOf(
        "if", "then", "else", "elif", "fi", "for", "while", "do", "done", "case", "esac", "in", "function",
        "return", "exit", "export", "local", "readonly", "set", "unset", "source", "alias", "echo", "cd", "pwd",
        "true", "false", "sudo", "then"
    )

    private val SQL_KEYWORDS = setOf(
        "select", "from", "where", "insert", "into", "values", "update", "set", "delete", "create", "table",
        "alter", "drop", "index", "view", "join", "inner", "left", "right", "full", "outer", "on", "as", "and",
        "or", "not", "null", "is", "in", "like", "between", "order", "by", "group", "having", "limit", "offset",
        "union", "all", "distinct", "primary", "key", "foreign", "references", "default", "case", "when", "then",
        "else", "end", "exists", "count", "sum", "avg", "min", "max", "begin", "commit", "rollback", "transaction",
        "if", "replace", "with", "returning", "asc", "desc", "and", "int", "varchar", "text", "date", "timestamp", "boolean"
    )

    private val CPP_KEYWORDS = C_LIKE + setOf(
        "auto", "bool", "char", "double", "float", "int", "long", "short", "signed", "unsigned", "sizeof",
        "typedef", "union", "struct", "extern", "namespace", "template", "typename", "using", "virtual",
        "override", "final", "nullptr", "constexpr", "decltype", "operator", "friend", "mutable", "explicit", "inline"
    )

    private val CSHARP_KEYWORDS = C_LIKE + setOf(
        "bool", "byte", "char", "decimal", "double", "float", "int", "long", "short", "string", "var", "object",
        "namespace", "using", "struct", "readonly", "sealed", "internal", "async", "await", "get", "set", "value",
        "foreach", "in", "is", "as", "lock", "params", "ref", "out", "base", "virtual", "override", "partial"
    )

    private val CSS_KEYWORDS = setOf(
        "important", "media", "keyframes", "import", "font-face", "supports", "and", "not", "only", "from", "to"
    )

    private val GROOVY_KEYWORDS = JAVA_KEYWORDS + setOf("def", "it")
    private val RUBY_KEYWORDS = setOf(
        "def", "end", "class", "module", "if", "elsif", "else", "unless", "while", "until", "for", "in", "do",
        "begin", "rescue", "ensure", "raise", "return", "yield", "true", "false", "nil", "self", "require", "include"
    )

    private fun keywordsFor(lang: String): Set<String> = when (lang) {
        "kotlin" -> KOTLIN_KEYWORDS
        "java" -> JAVA_KEYWORDS
        "javascript", "typescript" -> JS_KEYWORDS
        "python" -> PYTHON_KEYWORDS
        "go" -> GO_KEYWORDS
        "rust" -> RUST_KEYWORDS
        "shell" -> SHELL_KEYWORDS
        "sql" -> SQL_KEYWORDS
        "yaml" -> setOf("true", "false", "null", "yes", "no", "on", "off")
        "toml" -> setOf("true", "false")
        "json" -> setOf("true", "false", "null")
        "cpp" -> CPP_KEYWORDS
        "csharp" -> CSHARP_KEYWORDS
        "css" -> CSS_KEYWORDS
        "groovy" -> GROOVY_KEYWORDS
        "ruby" -> RUBY_KEYWORDS
        else -> C_LIKE
    }
}
