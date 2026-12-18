package com.aether.feature.auth.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class UsernameRulesTest {
    @Test
    fun persianHandlesMatchGateway() {
        assertEquals("کیان_12", UsernameRules.normalize("@كيان_۱۲"))
        assertNull(UsernameRules.normalize("کیaن"))
        assertNull(UsernameRules.normalize("پشتیبانی"))
    }

    @Test
    fun `handles are lower-cased and lose a leading at sign`() {
        assertEquals("ada_lovelace", UsernameRules.normalize("  @Ada_Lovelace "))
        assertEquals("r2d2", UsernameRules.normalize("R2D2"))
    }

    @Test
    fun `the server's rules are mirrored exactly`() {
        listOf("ab", "a".repeat(33), "1ada", "_ada", "ada_", "ad__a", "ada-l", "adá", "ada l", "admin", "aether", "").forEach {
            assertNull(UsernameRules.normalize(it), it)
        }
        assertEquals("abc", UsernameRules.normalize("abc"))
        assertEquals("a".repeat(32), UsernameRules.normalize("a".repeat(32)))
    }
}
