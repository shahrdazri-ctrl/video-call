package com.aether.core.database.search

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class FtsMatchExpressionTest {
    @Test
    fun `tokens become quoted prefix terms per dialect`() {
        assertEquals("\"hello\"* \"wor\"*", FtsMatchExpression.build("Hello wor", FtsMatchExpression.Dialect.FTS5))
        assertEquals("\"hello*\" \"wor*\"", FtsMatchExpression.build("Hello wor", FtsMatchExpression.Dialect.FTS4))
    }

    @Test
    fun `fts syntax in user input is neutralised`() {
        assertEquals(
            "\"a\"* \"or\"* \"b\"* \"not\"* \"body\"* \"c\"*",
            FtsMatchExpression.build("\"a\" OR b NOT body:c*", FtsMatchExpression.Dialect.FTS5),
        )
        assertNull(FtsMatchExpression.build("  \"*^-:() ", FtsMatchExpression.Dialect.FTS5))
    }

    @Test
    fun `unicode words and combining marks stay intact`() {
        assertEquals(listOf("café", "مرحبا", "日本語", "x2"), FtsMatchExpression.tokenize("Cafe\u0301, مرحبا! 日本語 x2"))
    }

    @Test
    fun `token count is bounded and duplicates removed`() {
        val tokens = FtsMatchExpression.tokenize((1..20).joinToString(" ") { "w${it % 10}" })
        assertEquals(FtsMatchExpression.MAX_TOKENS, tokens.size)
        assertEquals(tokens.distinct(), tokens)
    }
}
