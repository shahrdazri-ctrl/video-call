package com.aether.core.crypto.adversarial

import com.aether.core.crypto.NoSessionException
import com.aether.core.crypto.group.GroupCipher
import com.aether.core.crypto.group.PersistentSenderKeyStore
import com.aether.core.crypto.identity.ProtocolAddress
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * Phase 059 — after any removal every remaining member rotates; the removed member holds only old-epoch
 * chains, so no new message is decryptable by it, while all remaining members still read each other.
 * (Pairwise SKDM transport is covered in GroupCipherTest; here SKDMs are delivered directly.)
 */
class SenderKeyRotationPropertyTest {
    @ParameterizedTest
    @ValueSource(ints = [21, 22, 23, 24, 25, 26])
    fun `removed member cannot decrypt after rotation`(seed: Int) = runTest {
        val rnd = Random(seed)
        val group = UUID.nameUUIDFromBytes(byteArrayOf(seed.toByte()))
        val size = rnd.nextInt(3, 12)
        val members = (0 until size).map { ProtocolAddress("m$it", 1) }
        val ciphers = members.associateWith { GroupCipher(PersistentSenderKeyStore.inMemory(), it) }
        suspend fun distribute(to: Collection<ProtocolAddress>, rotate: Boolean) {
            for (sender in to) {
                val skdm = if (rotate) ciphers.getValue(sender).rotate(group) else ciphers.getValue(sender).createDistributionMessage(group)
                to.filter { it != sender }.forEach { ciphers.getValue(it).processDistributionMessage(sender, skdm) }
            }
        }
        distribute(members, rotate = false)
        val removed = members[rnd.nextInt(size)]
        val remaining = members - removed
        // Before removal the member reads everything.
        val pre = ciphers.getValue(remaining.first()).encrypt(group, "pre".toByteArray())
        assertEquals("pre", String(ciphers.getValue(removed).decrypt(remaining.first(), pre)))
        remaining.forEach { m -> ciphers.getValue(m).forgetSender(removed, group) }
        distribute(remaining, rotate = true)
        for (sender in remaining) {
            val ct = ciphers.getValue(sender).encrypt(group, "post-$sender".toByteArray())
            remaining.filter { it != sender }.forEach { assertEquals("post-$sender", String(ciphers.getValue(it).decrypt(sender, ct))) }
            assertThrows<NoSessionException> { runBlocking { ciphers.getValue(removed).decrypt(sender, ct) } }
        }
        val spoof = ciphers.getValue(removed).encrypt(group, "spoof".toByteArray())
        remaining.forEach { assertThrows<NoSessionException> { runBlocking { ciphers.getValue(it).decrypt(removed, spoof) } } }
    }
}
