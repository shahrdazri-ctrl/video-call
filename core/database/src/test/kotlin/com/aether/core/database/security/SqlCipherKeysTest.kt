package com.aether.core.database.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class SqlCipherKeysTest {
    @Test
    fun `raw key literal is x-quoted lowercase hex of the 32 byte key`() {
        val key = ByteArray(32) { it.toByte() }
        val literal = SqlCipherKeys.rawKeyLiteral(key)
        val expected = "x'" + key.joinToString("") { "%02x".format(it) } + "'"
        assertEquals(67, literal.size)
        assertEquals(expected, literal.toString(Charsets.US_ASCII))
    }

    @Test
    fun `high bit bytes are encoded without sign extension`() {
        val literal = SqlCipherKeys.rawKeyLiteral(ByteArray(32) { 0xFF.toByte() })
        assertEquals("x'" + "ff".repeat(32) + "'", literal.toString(Charsets.US_ASCII))
    }

    @Test
    fun `keys of the wrong size are rejected`() {
        assertThrows<IllegalArgumentException> { SqlCipherKeys.rawKeyLiteral(ByteArray(16)) }
    }
}
