package com.aether.feature.chat.markdown

import androidx.compose.runtime.Immutable

enum class TokenKind { KEYWORD, STRING, COMMENT, NUMBER, ANNOTATION }

@Immutable
data class CodeToken(val start: Int, val end: Int, val kind: TokenKind)

/**
 * Small single-pass lexer for fenced code blocks: keywords per language family, string/char literals, line and block
 * comments, numbers and annotations/decorators. Unknown languages get the C-family rules (good enough for most pastes).
 */
object CodeHighlighter {
    private val cFamily = setOf(
        "if", "else", "for", "while", "do", "return", "break", "continue", "switch", "case", "default", "new", "class",
        "interface", "enum", "struct", "public", "private", "protected", "static", "final", "const", "void", "true",
        "false", "null", "this", "try", "catch", "finally", "throw", "import", "package", "extends", "implements",
    )
    private val keywords: Map<String, Set<String>> = mapOf(
        "kotlin" to cFamily + setOf(
            "fun", "val", "var", "when", "is", "in", "object", "companion", "data", "sealed", "override", "suspend",
            "inline", "internal", "open", "abstract", "lateinit", "by", "as", "typealias", "it",
        ),
        "java" to cFamily + setOf("int", "long", "boolean", "double", "float", "char", "byte", "short", "abstract", "synchronized"),
        "javascript" to cFamily + setOf("function", "let", "var", "const", "async", "await", "export", "from", "typeof", "undefined", "of"),
        "typescript" to cFamily + setOf("function", "let", "const", "async", "await", "export", "from", "type", "interface", "readonly"),
        "python" to setOf(
            "def", "class", "if", "elif", "else", "for", "while", "return", "import", "from", "as", "with", "try", "except",
            "finally", "raise", "lambda", "yield", "pass", "break", "continue", "in", "is", "not", "and", "or", "None",
            "True", "False", "async", "await", "self",
        ),
        "go" to setOf(
            "func", "package", "import", "var", "const", "type", "struct", "interface", "map", "chan", "go", "defer",
            "if", "else", "for", "range", "return", "switch", "case", "default", "select", "nil", "true", "false",
        ),
        "rust" to setOf(
            "fn", "let", "mut", "pub", "struct", "enum", "impl", "trait", "use", "mod", "match", "if", "else", "for",
            "while", "loop", "return", "self", "Self", "true", "false", "async", "await", "move", "ref", "where",
        ),
        "swift" to cFamily + setOf("func", "let", "var", "guard", "struct", "protocol", "extension", "nil", "self", "init"),
        "shell" to setOf("if", "then", "else", "fi", "for", "do", "done", "while", "case", "esac", "function", "export", "echo", "local"),
        "sql" to setOf(
            "select", "from", "where", "insert", "into", "values", "update", "set", "delete", "create", "table", "join",
            "on", "and", "or", "not", "null", "order", "by", "group", "limit", "as", "index",
        ),
        "json" to setOf("true", "false", "null"),
    )
    private val aliases = mapOf(
        "kt" to "kotlin", "kts" to "kotlin", "js" to "javascript", "ts" to "typescript", "py" to "python",
        "rs" to "rust", "sh" to "shell", "bash" to "shell", "zsh" to "shell", "golang" to "go",
    )

    private fun family(language: String?): String {
        val key = language?.lowercase().orEmpty()
        return aliases[key] ?: key.takeIf { it in keywords } ?: "kotlin"
    }

    /** A single-pass lexer: one branch per token class is clearer than splitting the scanner state across helpers. */
    @Suppress("CyclomaticComplexMethod")
    fun highlight(code: String, language: String?): List<CodeToken> {
        val lang = family(language)
        val words = keywords.getValue(lang)
        val caseInsensitive = lang == "sql"
        val hashComments = lang == "python" || lang == "shell"
        val tokens = ArrayList<CodeToken>()
        var i = 0
        while (i < code.length) {
            val c = code[i]
            when {
                hashComments && c == '#' -> i = lineComment(code, i, tokens)
                !hashComments && code.startsWith("//", i) -> i = lineComment(code, i, tokens)
                lang == "sql" && code.startsWith("--", i) -> i = lineComment(code, i, tokens)
                !hashComments && code.startsWith("/*", i) -> {
                    val end = code.indexOf("*/", i + 2).let { if (it < 0) code.length else it + 2 }
                    tokens += CodeToken(i, end, TokenKind.COMMENT)
                    i = end
                }
                c == '"' || c == '\'' || c == '`' -> {
                    var j = i + 1
                    while (j < code.length && code[j] != c && code[j] != '\n') j += if (code[j] == '\\') 2 else 1
                    val end = (j + 1).coerceAtMost(code.length)
                    tokens += CodeToken(i, end, TokenKind.STRING)
                    i = end
                }
                c == '@' && i + 1 < code.length && code[i + 1].isLetter() -> {
                    var j = i + 1
                    while (j < code.length && (code[j].isLetterOrDigit() || code[j] == '_' || code[j] == '.')) j++
                    tokens += CodeToken(i, j, TokenKind.ANNOTATION)
                    i = j
                }
                c.isDigit() && (i == 0 || !code[i - 1].isLetterOrDigit() && code[i - 1] != '_') -> {
                    var j = i + 1
                    while (j < code.length && (code[j].isLetterOrDigit() || code[j] == '.' || code[j] == '_')) j++
                    tokens += CodeToken(i, j, TokenKind.NUMBER)
                    i = j
                }
                c.isLetter() || c == '_' -> {
                    var j = i + 1
                    while (j < code.length && (code[j].isLetterOrDigit() || code[j] == '_')) j++
                    val word = code.substring(i, j)
                    if (word in words || caseInsensitive && word.lowercase() in words) tokens += CodeToken(i, j, TokenKind.KEYWORD)
                    i = j
                }
                else -> i++
            }
        }
        return tokens
    }

    private fun lineComment(code: String, from: Int, tokens: MutableList<CodeToken>): Int {
        val end = code.indexOf('\n', from).let { if (it < 0) code.length else it }
        tokens += CodeToken(from, end, TokenKind.COMMENT)
        return end
    }
}
