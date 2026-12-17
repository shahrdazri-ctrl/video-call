package com.aether.core.crypto.twostep

import com.aether.core.crypto.primitives.Argon2Params
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class RegistrationLockKeyTest {
    private val fast = Argon2Params(iterations = 1, memoryKiB = 1024)

    @Test
    fun `a new device derives the same token from the PIN and number alone`() {
        val oldPhone = RegistrationLockKey.derive("123456".toCharArray(), "+14155550123", fast)
        val newPhone = RegistrationLockKey.derive("123456".toCharArray(), "+14155550123", fast)
        assertEquals(RegistrationLockKey.TOKEN_BYTES, oldPhone.size)
        assertArrayEquals(oldPhone, newPhone)
    }

    @Test
    fun `different PINs and different numbers give unrelated tokens`() {
        val base = RegistrationLockKey.derive("123456".toCharArray(), "+14155550123", fast)
        assertFalse(base.contentEquals(RegistrationLockKey.derive("123457".toCharArray(), "+14155550123", fast)))
        assertFalse(base.contentEquals(RegistrationLockKey.derive("123456".toCharArray(), "+14155550124", fast)))
    }

    @Test
    fun `salt is domain separated and 16 bytes`() {
        assertEquals(16, RegistrationLockKey.salt("+441632960961").size)
        assertFalse(RegistrationLockKey.salt("+441632960961").contentEquals(RegistrationLockKey.salt("+441632960962")))
    }

    @Test
    fun `rejects numbers that are not E164`() {
        assertThrows<IllegalArgumentException> { RegistrationLockKey.derive("123456".toCharArray(), "4155550123", fast) }
    }
}
