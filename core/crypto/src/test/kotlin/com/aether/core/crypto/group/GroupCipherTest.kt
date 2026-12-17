package com.aether.core.crypto.group

import com.aether.core.crypto.DuplicateMessageException
import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.InvalidSignatureException
import com.aether.core.crypto.NoSessionException
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.crypto.testing.TestParty
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class GroupCipherTest {
    private val groupId = UUID.randomUUID()

    private class Member(name: String) {
        val party = TestParty(name, oneTimeCount = 5)
        val cipher = GroupCipher(PersistentSenderKeyStore.inMemory(), party.address)
        val coordinator = GroupSessionCoordinator(cipher, party.sessions)
    }

    private suspend fun connect(members: List<Member>) {
        for (a in members) {
            for (b in members) {
                if (a !== b && !a.party.sessions.hasSession(b.party.address)) {
                    a.party.startSessionWith(b.party)
                    // Complete the handshake both ways so either side can send.
                    b.party.sessions.decrypt(a.party.address, a.party.sessions.encrypt(b.party.address, "hello".toByteArray()).serialize())
                }
            }
        }
    }

    private suspend fun distributeAll(members: List<Member>) {
        for (sender in members) {
            val others = members.filter { it !== sender }
            sender.coordinator.distribute(groupId, others.map { it.party.address }).forEach { fan ->
                deliver(members, sender, fan)
            }
        }
    }

    private suspend fun deliver(members: List<Member>, sender: Member, fan: SenderKeyFanOut) {
        val recipient = members.first { it.party.address == fan.recipient }
        recipient.coordinator.receiveDistribution(sender.party.address, fan.message.serialize())
    }

    @Test
    fun `members exchange group messages through sender keys`() = runTest {
        val members = listOf(Member("a"), Member("b"), Member("c"))
        connect(members)
        distributeAll(members)
        val (a, b, c) = members
        val ct = a.cipher.encrypt(groupId, "hello group".toByteArray())
        assertEquals("hello group", String(b.cipher.decrypt(a.party.address, ct)))
        assertEquals("hello group", String(c.cipher.decrypt(a.party.address, ct)))
        val fromC = c.cipher.encrypt(groupId, "from c".toByteArray())
        assertEquals("from c", String(a.cipher.decrypt(c.party.address, fromC)))
    }

    @Test
    fun `out of order, duplicates, tampering and forged signatures`() = runTest {
        val a = GroupCipher(PersistentSenderKeyStore.inMemory(), ProtocolAddress("a", 1))
        val b = GroupCipher(PersistentSenderKeyStore.inMemory(), ProtocolAddress("b", 1))
        val aAddr = ProtocolAddress("a", 1)
        b.processDistributionMessage(aAddr, a.createDistributionMessage(groupId))
        val msgs = (0 until 30).map { a.encrypt(groupId, "m$it".toByteArray()) }
        msgs.withIndex().shuffled(java.util.Random(7)).forEach { (i, m) -> assertEquals("m$i", String(b.decrypt(aAddr, m))) }
        assertThrows<DuplicateMessageException> { runBlocking { b.decrypt(aAddr, msgs[3]) } }
        val next = a.encrypt(groupId, "next".toByteArray())
        val flipped = next.copyOf().also { it[30] = (it[30].toInt() xor 1).toByte() }
        assertThrows<InvalidSignatureException> { runBlocking { b.decrypt(aAddr, flipped) } }
        val sigFlip = next.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertThrows<InvalidSignatureException> { runBlocking { b.decrypt(aAddr, sigFlip) } }
        assertEquals("next", String(b.decrypt(aAddr, next)))
    }

    @Test
    fun `too far ahead iteration is rejected`() = runTest {
        val aAddr = ProtocolAddress("a", 1)
        val a = GroupCipher(PersistentSenderKeyStore.inMemory(), aAddr)
        val b = GroupCipher(PersistentSenderKeyStore.inMemory(), ProtocolAddress("b", 1))
        b.processDistributionMessage(aAddr, a.createDistributionMessage(groupId))
        repeat(GroupCipher.MAX_FORWARD + 1) { a.encrypt(groupId, byteArrayOf()) }
        assertThrows<InvalidMessageException> { runBlocking { b.decrypt(aAddr, a.encrypt(groupId, byteArrayOf(1))) } }
    }

    @Test
    fun `replayed older distribution message cannot rewind a chain`() = runTest {
        val aAddr = ProtocolAddress("a", 1)
        val a = GroupCipher(PersistentSenderKeyStore.inMemory(), aAddr)
        val b = GroupCipher(PersistentSenderKeyStore.inMemory(), ProtocolAddress("b", 1))
        val skdm = a.createDistributionMessage(groupId)
        b.processDistributionMessage(aAddr, skdm)
        val m0 = a.encrypt(groupId, "zero".toByteArray())
        b.decrypt(aAddr, m0)
        b.processDistributionMessage(aAddr, SenderKeyDistributionMessage.deserialize(skdm.serialize()))
        assertThrows<DuplicateMessageException> { runBlocking { b.decrypt(aAddr, m0) } }
    }

    @Test
    fun `removal rotates epochs so the removed member cannot decrypt and is no longer accepted`() = runTest {
        val members = listOf(Member("a"), Member("b"), Member("c"), Member("evicted"))
        connect(members)
        distributeAll(members)
        val (a, b, c, evicted) = members
        val before = a.cipher.encrypt(groupId, "before".toByteArray())
        assertEquals("before", String(evicted.cipher.decrypt(a.party.address, before)))
        val remaining = listOf(a, b, c)
        val oldKeyId = a.cipher.createDistributionMessage(groupId).keyId
        for (m in remaining) {
            m.coordinator.onMembershipChanged(
                groupId, MembershipChange.MEMBER_REMOVED, listOf(evicted.party.address),
                remaining.filter { it !== m }.map { it.party.address },
            ).forEach { fan ->
                deliver(remaining, m, fan)
            }
        }
        assertNotEquals(oldKeyId, a.cipher.createDistributionMessage(groupId).keyId)
        val after = a.cipher.encrypt(groupId, "after".toByteArray())
        assertEquals("after", String(b.cipher.decrypt(a.party.address, after)))
        assertEquals("after", String(c.cipher.decrypt(a.party.address, after)))
        assertThrows<NoSessionException> { runBlocking { evicted.cipher.decrypt(a.party.address, after) } }
        // The evicted member's old chain is gone everywhere: its messages are rejected.
        val injected = evicted.cipher.encrypt(groupId, "spoof".toByteArray())
        assertThrows<NoSessionException> { runBlocking { b.cipher.decrypt(evicted.party.address, injected) } }
    }

    @Test
    fun `group size is capped at 1024`() = runTest {
        val a = Member("a")
        val tooMany = (1..1024).map { ProtocolAddress("m$it", 1) }
        assertThrows<IllegalArgumentException> { runBlocking { a.coordinator.distribute(groupId, tooMany) } }
    }

    @Test
    fun `record serialization round trip`() = runTest {
        val store = PersistentSenderKeyStore.inMemory()
        val a = GroupCipher(store, ProtocolAddress("a", 1))
        a.createDistributionMessage(groupId)
        a.encrypt(groupId, byteArrayOf(1))
        val rec = store.loadSenderKey(ProtocolAddress("a", 1), groupId)!!
        assertEquals(1, SenderKeyRecord.deserialize(rec.serialize()).states.single().currentIteration)
    }
}
