package com.aether.feature.settings.security

import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import com.aether.core.crypto.primitives.Argon2Params
import com.aether.core.crypto.twostep.RegistrationLockKey
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class TwoStepPinManagerTest {
    private class RecordingGateway(var phone: String? = PHONE) : TwoStepVerificationGateway {
        val tokens = mutableListOf<ByteArray?>()
        override suspend fun setRegistrationLock(token: ByteArray?) {
            tokens += token?.copyOf()
        }

        override suspend fun accountPhoneNumber(): String? = phone
    }

    private val dispatcher = StandardTestDispatcher()
    private val clock = FakeClock()
    private val store = InMemorySecureBlobStore()
    private val gateway = RecordingGateway()
    private val fastParams = Argon2Params(iterations = 1, memoryKiB = 64, parallelism = 1)

    private fun manager() =
        TwoStepPinManager(store, gateway, clock, SingleAetherDispatchers(dispatcher), fastParams, lockParams = fastParams)

    private fun run(block: suspend TestScope.() -> Unit) = runTest(dispatcher) { block() }

    @Test
    fun `enable stores verifier and uploads a lock token`() = run {
        val pins = manager()
        pins.enable("123456".toCharArray())
        assertTrue(pins.status.value.enabled)
        assertEquals(32, gateway.tokens.single()?.size)
        val stored = store.snapshot().values.single()
        assertFalse(String(stored, Charsets.ISO_8859_1).contains("123456"))
        assertEquals(PinVerification.Correct, pins.verify("123456".toCharArray()))
        assertTrue(manager().refresh().enabled)
    }

    @Test
    fun `wrong pins count down then lock out with backoff`() = run {
        val pins = manager()
        pins.enable("246810".toCharArray())
        repeat(TwoStepPinManager.FREE_ATTEMPTS - 1) { i ->
            val result = pins.verify("000000".toCharArray())
            assertEquals(PinVerification.Wrong(TwoStepPinManager.FREE_ATTEMPTS - 1 - i), result)
        }
        val locked = pins.verify("000000".toCharArray())
        assertTrue(locked is PinVerification.LockedOut)
        assertEquals(PinVerification.LockedOut((locked as PinVerification.LockedOut).untilMillis), pins.verify("246810".toCharArray()))
        clock.advanceBy(31_000)
        assertEquals(PinVerification.Correct, pins.verify("246810".toCharArray()))
        assertEquals(0, pins.status.value.failedAttempts)
    }

    @Test
    fun `change and disable require the current pin`() = run {
        val pins = manager()
        pins.enable("111111".toCharArray())
        assertTrue(pins.change("999999".toCharArray(), "222222".toCharArray()) is PinVerification.Wrong)
        assertEquals(PinVerification.Correct, pins.change("111111".toCharArray(), "222222".toCharArray()))
        assertEquals(PinVerification.Correct, pins.verify("222222".toCharArray()))
        assertEquals(PinVerification.Correct, pins.disable("222222".toCharArray()))
        assertNull(gateway.tokens.last())
        assertFalse(pins.status.value.enabled)
        assertEquals(PinVerification.NotEnabled, pins.verify("222222".toCharArray()))
    }

    @Test
    fun `the lock token is re-derivable on a new phone from the pin and number alone`() = run {
        val pins = manager()
        pins.enable("135790".toCharArray())
        pins.enable("135790".toCharArray())
        val (first, second) = gateway.tokens.map { assertNotNull(it); it!! }
        assertArrayEquals(first, second)
        assertArrayEquals(RegistrationLockKey.derive("135790".toCharArray(), PHONE, fastParams), first)
        val verifiers = store.snapshot().values.single()
        assertFalse(String(verifiers, Charsets.ISO_8859_1).contains(String(first, Charsets.ISO_8859_1)))
    }

    @Test
    fun `passkey-only accounts keep a local pin without uploading a lock`() = run {
        gateway.phone = null
        val pins = manager()
        pins.enable("135790".toCharArray())
        assertTrue(gateway.tokens.isEmpty())
        assertEquals(PinVerification.Correct, pins.verify("135790".toCharArray()))
    }

    private companion object {
        const val PHONE = "+14155550123"
    }

    @Test
    fun `invalid pins are rejected`() = run {
        assertThrows<IllegalArgumentException> { manager().enable("12a456".toCharArray()) }
        assertFalse(TwoStepPinManager.isValidPin("12345".toCharArray()))
    }

    @Test
    fun `lockout grows exponentially and is capped`() {
        assertEquals(0L, TwoStepPinManager.lockoutUntil(4, 0))
        assertEquals(30_000L, TwoStepPinManager.lockoutUntil(5, 0))
        assertEquals(60_000L, TwoStepPinManager.lockoutUntil(6, 0))
        assertEquals(24 * 60 * 60 * 1000L, TwoStepPinManager.lockoutUntil(40, 0))
    }
}
