package com.aether.core.database.search

import java.text.Normalizer

/**
 * Turns free user input into a safe FTS `MATCH` expression: every token becomes a quoted prefix term and terms
 * are implicitly AND-ed. Quoting neutralises FTS syntax (`AND`, `OR`, `NOT`, `NEAR`, `-`, `^`, column filters,
 * unbalanced quotes), so no user input can produce a malformed query or an operator.
 */
object FtsMatchExpression {
    const val MAX_TOKENS = 8

    enum class Dialect { FTS4, FTS5 }

    /** Splits [input] into lowercase search tokens (letters, digits and combining marks). */
    fun tokenize(input: String): List<String> {
        val text = Normalizer.normalize(input, Normalizer.Form.NFC)
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isTokenChar(cp)) {
                current.appendCodePoint(cp)
            } else if (current.isNotEmpty()) {
                tokens += current.toString().lowercase()
                current.setLength(0)
            }
            i += Character.charCount(cp)
        }
        if (current.isNotEmpty()) tokens += current.toString().lowercase()
        return tokens.distinct().take(MAX_TOKENS)
    }

    /** Returns the MATCH expression, or `null` when the input has no searchable token. */
    fun build(input: String, dialect: Dialect): String? {
        val tokens = tokenize(input)
        if (tokens.isEmpty()) return null
        return tokens.joinToString(" ") { token ->
            when (dialect) {
                Dialect.FTS5 -> "\"$token\"*"
                Dialect.FTS4 -> "\"$token*\""
            }
        }
    }

    private fun isTokenChar(cp: Int): Boolean = Character.isLetterOrDigit(cp) ||
        Character.getType(cp) == Character.NON_SPACING_MARK.toInt() ||
        Character.getType(cp) == Character.COMBINING_SPACING_MARK.toInt()
}
