package com.aether.feature.chat.markdown

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MarkdownParserTest {
    private fun inline(source: String) = MarkdownParser.parseInline(source)

    @Test
    fun `plain text stays plain`() {
        val doc = MarkdownParser.parse("hello there")
        assertTrue(doc.isPlainText)
        assertEquals(1, doc.blocks.size)
    }

    @Test
    fun `bold italic strike code and spoiler ranges`() {
        val text = inline("**b** *i* ~~s~~ `c` ||x||")
        assertEquals("b i s c x", text.text)
        assertEquals(
            listOf(InlineStyle.BOLD, InlineStyle.ITALIC, InlineStyle.STRIKETHROUGH, InlineStyle.CODE, InlineStyle.SPOILER),
            text.ranges.sortedBy { it.start }.map { it.style },
        )
        val spoiler = text.ranges.single { it.style == InlineStyle.SPOILER }
        assertEquals("x", text.text.substring(spoiler.start, spoiler.end))
        assertEquals(0, spoiler.spoilerIndex)
    }

    @Test
    fun `snake_case and unclosed markers render literally`() {
        assertEquals("snake_case_name", inline("snake_case_name").text)
        assertTrue(inline("snake_case_name").ranges.isEmpty())
        assertEquals("**open", inline("**open").text)
        assertEquals("*a*", inline("\\*a\\*").text)
    }

    @Test
    fun `inline code is literal`() {
        val text = inline("`**not bold**`")
        assertEquals("**not bold**", text.text)
        assertEquals(listOf(InlineStyle.CODE), text.ranges.map { it.style })
    }

    @Test
    fun `fenced code blocks with language and quotes split into blocks`() {
        val doc = MarkdownParser.parse("intro\n```kotlin\nval x = 1\n```\n> quoted\nafter")
        val kinds = doc.blocks.map { it::class.simpleName }
        assertEquals(listOf("Paragraph", "CodeBlock", "Quote", "Paragraph"), kinds)
        val code = doc.blocks[1] as MarkdownBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("val x = 1", code.code)
        assertFalse(doc.isPlainText)
    }

    @Test
    fun `unclosed fence runs to the end`() {
        val doc = MarkdownParser.parse("```\nline1\nline2")
        assertEquals("line1\nline2", (doc.blocks.single() as MarkdownBlock.CodeBlock).code)
    }

    @Test
    fun `multiple spoilers get distinct indices`() {
        val doc = MarkdownParser.parse("||a|| and ||b||")
        assertEquals(2, doc.spoilerCount)
    }

    @Test
    fun `code highlighter tokenizes keywords strings and comments`() {
        val tokens = CodeHighlighter.highlight("val s = \"hi\" // note", "kotlin")
        val kinds = tokens.map { it.kind }.toSet()
        assertTrue(kinds.size >= 3, "kinds=$kinds")
    }
}
