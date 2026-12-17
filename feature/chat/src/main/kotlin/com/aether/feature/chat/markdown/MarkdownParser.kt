package com.aether.feature.chat.markdown

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** Inline style applied to a character range of an [InlineText]. */
enum class InlineStyle { BOLD, ITALIC, STRIKETHROUGH, CODE, SPOILER }

/** Half-open `[start, end)` range of [style]; spoilers carry a per-message [spoilerIndex] for tap-to-reveal. */
@Immutable
data class StyleRange(val start: Int, val end: Int, val style: InlineStyle, val spoilerIndex: Int = -1)

/** Plain text (markers removed) plus the style ranges that apply to it. */
@Immutable
data class InlineText(val text: String, val ranges: ImmutableList<StyleRange>) {
    val isPlain: Boolean get() = ranges.isEmpty()
}

@Immutable
sealed interface MarkdownBlock {
    data class Paragraph(val content: InlineText) : MarkdownBlock

    data class Quote(val content: InlineText) : MarkdownBlock

    data class CodeBlock(val language: String?, val code: String) : MarkdownBlock
}

@Immutable
data class MarkdownDocument(val blocks: ImmutableList<MarkdownBlock>, val spoilerCount: Int) {
    /** True when the message is a single paragraph without any formatting (rendered by the fast plain-text path). */
    val isPlainText: Boolean
        get() = blocks.size == 1 && (blocks[0] as? MarkdownBlock.Paragraph)?.content?.isPlain == true

    companion object {
        val EMPTY = MarkdownDocument(persistentListOf(), 0)
    }
}

/**
 * Phase 105 — zero-allocation-in-composition chat markdown: parsed once per message body (off the main thread by the
 * paging mapper or in `remember`), rendered as `AnnotatedString`s.
 *
 * Blocks: fenced code blocks (```lang … ```; an unclosed fence runs to the end), blockquotes (`> `), paragraphs.
 * Inline: `**bold**`, `*italic*` / `_italic_` (underscores only at word boundaries so snake_case stays intact),
 * `~~strike~~`, `` `code` `` (literal), `||spoiler||`; `\` escapes the next character. Markers that do not close
 * render literally. Inline markers nest (`**bold *and italic***`).
 */
object MarkdownParser {
    private const val FENCE = "```"
    private const val TRIPLE = 3
    private val delimiters = listOf("**", "~~", "||", "*", "_")

    fun parse(source: String): MarkdownDocument {
        if (source.isEmpty()) return MarkdownDocument.EMPTY
        val blocks = mutableListOf<MarkdownBlock>()
        val spoilers = intArrayOf(0)
        val lines = source.split('\n')
        val paragraph = mutableListOf<String>()
        val quote = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                blocks += MarkdownBlock.Paragraph(parseInline(paragraph.joinToString("\n"), spoilers))
                paragraph.clear()
            }
        }

        fun flushQuote() {
            if (quote.isNotEmpty()) {
                blocks += MarkdownBlock.Quote(parseInline(quote.joinToString("\n"), spoilers))
                quote.clear()
            }
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trimStart()
            when {
                trimmed.startsWith(FENCE) -> {
                    flushParagraph()
                    flushQuote()
                    val language = trimmed.removePrefix(FENCE).trim().takeIf { it.isNotEmpty() && it.all(::isLanguageChar) }
                    val body = mutableListOf<String>()
                    i++
                    while (i < lines.size && !lines[i].trimStart().startsWith(FENCE)) {
                        body += lines[i]
                        i++
                    }
                    blocks += MarkdownBlock.CodeBlock(language, body.joinToString("\n"))
                }
                trimmed.startsWith(">") -> {
                    flushParagraph()
                    quote += trimmed.removePrefix(">").removePrefix(" ")
                }
                else -> {
                    flushQuote()
                    paragraph += line
                }
            }
            i++
        }
        flushParagraph()
        flushQuote()
        return MarkdownDocument(blocks.toImmutableList(), spoilers[0])
    }

    private fun isLanguageChar(c: Char) = c.isLetterOrDigit() || c == '+' || c == '#' || c == '-' || c == '.'

    /** Parses inline markup of one block; [spoilerCounter] numbers spoilers across the whole document. */
    fun parseInline(source: String, spoilerCounter: IntArray = intArrayOf(0)): InlineText {
        val out = StringBuilder(source.length)
        val ranges = mutableListOf<StyleRange>()
        parseRange(source, 0, source.length, out, ranges, spoilerCounter)
        return InlineText(out.toString(), ranges.sortedWith(compareBy({ it.start }, { -it.end })).toImmutableList())
    }

    private fun parseRange(s: String, from: Int, to: Int, out: StringBuilder, ranges: MutableList<StyleRange>, spoilers: IntArray) {
        var i = from
        while (i < to) {
            val c = s[i]
            if (c == '\\' && i + 1 < to && isEscapable(s[i + 1])) {
                out.append(s[i + 1])
                i += 2
                continue
            }
            if (c == '`') {
                val close = s.indexOf('`', i + 1).takeIf { it in (i + 2) until to }
                if (close != null) {
                    val start = out.length
                    out.append(s, i + 1, close)
                    ranges += StyleRange(start, out.length, InlineStyle.CODE)
                    i = close + 1
                    continue
                }
            }
            val delimiter = delimiters.firstOrNull { s.startsWith(it, i) && i + it.length <= to }
            if (delimiter != null && opens(s, i, delimiter, to)) {
                val close = findClose(s, i + delimiter.length, to, delimiter)
                if (close != null) {
                    val start = out.length
                    parseRange(s, i + delimiter.length, close, out, ranges, spoilers)
                    val style = styleOf(delimiter)
                    val spoilerIndex = if (style == InlineStyle.SPOILER) spoilers[0]++ else -1
                    ranges += StyleRange(start, out.length, style, spoilerIndex)
                    i = close + delimiter.length
                    continue
                }
            }
            out.append(c)
            i++
        }
    }

    private fun isEscapable(c: Char) = c in "\\*_~`|>"

    private fun styleOf(delimiter: String) = when (delimiter) {
        "**" -> InlineStyle.BOLD
        "~~" -> InlineStyle.STRIKETHROUGH
        "||" -> InlineStyle.SPOILER
        else -> InlineStyle.ITALIC
    }

    /** An opener must be followed by non-whitespace; `_` additionally must not follow a letter or digit. */
    private fun opens(s: String, at: Int, delimiter: String, to: Int): Boolean {
        val next = at + delimiter.length
        if (next >= to || s[next].isWhitespace()) return false
        if (delimiter == "_" && at > 0 && s[at - 1].isLetterOrDigit()) return false
        if (delimiter == "*" && s.startsWith("**", at)) return false
        return true
    }

    /** Finds the matching closer: preceded by non-whitespace, and for `_` not followed by a letter or digit. */
    private fun findClose(s: String, from: Int, to: Int, delimiter: String): Int? {
        var j = from
        while (j < to) {
            val c = s[j]
            if (c == '\\') {
                j += 2
                continue
            }
            if (c == '`') {
                val skip = s.indexOf('`', j + 1)
                if (skip in (j + 2) until to) {
                    j = skip + 1
                    continue
                }
            }
            if (s.startsWith(delimiter, j) && j + delimiter.length <= to && j > from && !s[j - 1].isWhitespace()) {
                val after = j + delimiter.length
                when (delimiter) {
                    "*" -> if ((after >= to || s[after] != '*') && s[j - 1] != '*') return j
                    "**" -> return if (s.startsWith("***", j) && j + TRIPLE <= to) j + 1 else j
                    "_" -> if (after >= s.length || !s[after].isLetterOrDigit()) return j
                    else -> return j
                }
            }
            j++
        }
        return null
    }
}
