package com.aether.feature.chat.markdown

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Phase 119 — Markdown and spoiler edge cases that the chat bubble must render predictably. */
class MarkdownEdgeCaseTest {
    private fun inline(source: String) = MarkdownParser.parseInline(source)

    @Test
    fun `styles nest inside a spoiler and keep its index`() {
        val text = inline("||**secret** plan||")
        assertEquals("secret plan", text.text)
        val spoiler = text.ranges.single { it.style == InlineStyle.SPOILER }
        assertEquals(0 to 11, spoiler.start to spoiler.end)
        val bold = text.ranges.single { it.style == InlineStyle.BOLD }
        assertTrue(bold.start >= spoiler.start && bold.end <= spoiler.end)
    }

    @Test
    fun `spoiler markers inside inline code are literal`() {
        val text = inline("`a || b`")
        assertEquals("a || b", text.text)
        assertEquals(listOf(InlineStyle.CODE), text.ranges.map { it.style })
    }

    @Test
    fun `unclosed and empty spoilers render literally`() {
        assertEquals("||open", inline("||open").text)
        assertTrue(inline("||open").ranges.isEmpty())
        assertEquals(0, MarkdownParser.parse("a |||| b").spoilerCount)
    }

    @Test
    fun `escaped pipes are not spoilers`() {
        val text = inline("\\|\\|nope\\|\\|")
        assertEquals("||nope||", text.text)
        assertTrue(text.ranges.isEmpty())
    }

    @Test
    fun `spoiler indices continue across paragraphs and quotes`() {
        val doc = MarkdownParser.parse("||one||\n> ||two||\nthen ||three||")
        assertEquals(3, doc.spoilerCount)
        val indices = doc.blocks.flatMap { block ->
            when (block) {
                is MarkdownBlock.Paragraph -> block.content.ranges
                is MarkdownBlock.Quote -> block.content.ranges
                is MarkdownBlock.CodeBlock -> emptyList()
            }
        }.filter { it.style == InlineStyle.SPOILER }.map { it.spoilerIndex }
        assertEquals(listOf(0, 1, 2), indices)
    }

    @Test
    fun `spoilers inside a code fence are not counted`() {
        val doc = MarkdownParser.parse("```\n||not a spoiler||\n```")
        assertEquals(0, doc.spoilerCount)
        assertEquals("||not a spoiler||", (doc.blocks.single() as MarkdownBlock.CodeBlock).code)
    }

    @Test
    fun `unicode and emoji keep correct range offsets`() {
        val text = inline("👋 **héllo** ||🙈||")
        assertEquals("👋 héllo 🙈", text.text)
        val bold = text.ranges.single { it.style == InlineStyle.BOLD }
        assertEquals("héllo", text.text.substring(bold.start, bold.end))
        val spoiler = text.ranges.single { it.style == InlineStyle.SPOILER }
        assertEquals("🙈", text.text.substring(spoiler.start, spoiler.end))
    }
}
