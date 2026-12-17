package com.aether.core.crypto.vault

import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import com.aether.core.crypto.primitives.Argon2Params
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VaultManagerTest {
    private val clock = FakeClock()
    private val kdfCalls = AtomicInteger()
    private val argon = VaultKdf.argon2id(Argon2Params(iterations = 1, memoryKiB = 64, parallelism = 1))
    private val countingKdf = VaultKdf { pin, salt -> kdfCalls.incrementAndGet().let { argon.derive(pin, salt) } }

    private fun vault(store: InMemorySecureBlobStore = InMemorySecureBlobStore()) = VaultManager(store, clock, countingKdf)

    private suspend fun unlocked(v: VaultManager, pin: String): ProfileSession =
        (v.unlock(pin.toCharArray()) as VaultUnlockResult.Unlocked).session

    @Test
    fun `real and decoy pins open separate isolated profiles`() = runTest {
        val v = vault()
        v.setup("246810".toCharArray(), decoyPin = "135790".toCharArray())
        val real = unlocked(v, "246810")
        assertEquals(VaultState.Unlocked(real.profileId), v.state.value)
        v.lock(real)
        val decoy = unlocked(v, "135790")
        assertNotEquals(real.profileId, decoy.profileId)
        assertFalse(unlocked(v, "246810").profileKey.contentEquals(decoy.profileKey))
        // Keys are deterministic functions of the PIN: re-unlocking yields the same profile key.
        assertTrue(unlocked(v, "135790").profileKey.contentEquals(unlocked(v, "135790").profileKey))
    }

    @Test
    fun `real, decoy and wrong pins run the same work and give the same output shape`() = runTest {
        val v = vault()
        v.setup("111111".toCharArray(), "222222".toCharArray())
        val costs = listOf("111111", "222222", "333333").map { pin ->
            kdfCalls.set(0)
            val result = v.unlock(pin.toCharArray())
            if (result is VaultUnlockResult.Unlocked) {
                assertEquals(32, result.session.profileKey.size)
                assertEquals(32, result.session.profileId.value.length)
                assertEquals(ProfileSession::class, result.session::class)
            }
            kdfCalls.get()
        }
        assertEquals(listOf(VaultManager.SLOTS, VaultManager.SLOTS, VaultManager.SLOTS), costs)
    }

    @Test
    fun `stored config does not reveal whether a decoy exists or which slot is real`() = runTest {
        val withDecoy = InMemorySecureBlobStore()
        val withoutDecoy = InMemorySecureBlobStore()
        vault(withDecoy).setup("111111".toCharArray(), "222222".toCharArray())
        vault(withoutDecoy).setup("111111".toCharArray())
        assertEquals(vault(withDecoy).storedSize(), vault(withoutDecoy).storedSize())
        // Real slot position is randomised across setups.
        val positions = (1..24).map {
            val store = InMemorySecureBlobStore()
            val v = VaultManager(store, clock, argon)
            v.setup("111111".toCharArray())
            (v.unlock("111111".toCharArray()) as VaultUnlockResult.Unlocked).session.slotIndex
        }.toSet()
        assertEquals(setOf(0, 1), positions)
    }

    @Test
    fun `observable state exposes only the opaque profile id`() = runTest {
        val v = vault()
        v.refreshState()
        assertEquals(VaultState.NotConfigured, v.state.value)
        v.setup("111111".toCharArray(), "222222".toCharArray())
        val decoy = unlocked(v, "222222")
        val state = v.state.value as VaultState.Unlocked
        assertEquals(decoy.profileId, state.profileId)
        assertFalse(state.toString().contains("decoy", ignoreCase = true))
        assertFalse(state.toString().contains("real", ignoreCase = true))
        assertFalse(decoy.toString().contains(decoy.profileKey.joinToString()))
    }

    @Test
    fun `wrong pins back off exponentially after five attempts`() = runTest {
        val v = vault()
        v.setup("111111".toCharArray())
        repeat(4) { assertEquals(VaultUnlockResult.Failed(0), v.unlock("000000".toCharArray())) }
        val fifth = v.unlock("000000".toCharArray()) as VaultUnlockResult.Failed
        assertEquals(30_000, fifth.retryAfterMillis)
        // Even the right PIN is refused during lockout, without running the KDF.
        kdfCalls.set(0)
        assertTrue(v.unlock("111111".toCharArray()) is VaultUnlockResult.Failed)
        assertEquals(0, kdfCalls.get())
        clock.advanceBy(30_000)
        assertTrue(v.unlock("111111".toCharArray()) is VaultUnlockResult.Unlocked)
        assertEquals(3_600_000, VaultManager.backoffMillis(40))
    }

    @Test
    fun `replacing the other slot adds a decoy without touching the unlocked profile`() = runTest {
        val v = vault()
        v.setup("111111".toCharArray())
        val real = unlocked(v, "111111")
        v.replaceOtherSlot(real, "999999".toCharArray())
        val decoy = unlocked(v, "999999")
        assertNotEquals(real.profileId, decoy.profileId)
        assertEquals(real.profileId, unlocked(v, "111111").profileId)
    }
}
