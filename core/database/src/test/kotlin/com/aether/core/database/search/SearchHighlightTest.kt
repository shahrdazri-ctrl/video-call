package com.aether.core.database.search

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SearchHighlightTest {
    @Test
    fun `markers resolve into plain text and ranges`() {
        val s = SearchHighlight.START
        val e = SearchHighlight.END
        val parsed = SearchHighlight.parse("${s}Hello$e brave ${s}world$e…")
        assertEquals("Hello brave world…", parsed.text)
        assertEquals(listOf(0 until 5, 12 until 17), parsed.matches)
    }

    @Test
    fun `unbalanced markers are tolerated`() {
        assertEquals(HighlightedText("abc", emptyList()), SearchHighlight.parse("a${SearchHighlight.END}bc${SearchHighlight.START}"))
    }
}
