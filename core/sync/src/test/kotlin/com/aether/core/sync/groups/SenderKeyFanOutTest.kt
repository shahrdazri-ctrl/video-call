package com.aether.core.sync.groups

import com.aether.core.common.id.Ulid
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.database.model.MemberStatus
import com.aether.core.proto.WireIds
import com.aether.core.proto.WireIds.toByteString
import com.aether.core.proto.wire.EncryptedMessage
import com.aether.core.sync.fanout.SenderKeyShareLedger
import com.aether.core.sync.inbound.Opened
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Phase 110 / gap G4: group traffic is one Sender-Key ciphertext on the wire, fanned out by the relay. */
@RunWith(RobolectricTestRunner::class)
class SenderKeyFanOutTest {
    private val net = GroupNetwork()
    private val alice = net.device("alice")
    private val bob = net.device("bob")
    private val carol = net.device("carol")

    private suspend fun groupOfThree(): Ulid {
        net.connectAll()
        val id = alice.groups.createGroup(NewGroup("Ops", null, listOf(bob.userId, carol.userId)))
        net.deliverAll()
        return id
    }

    private fun Device.texts(groupId: Ulid): List<String> = runBlocking {
        db.messageDao().observeLatest(groupId, 500).first().sortedBy { it.message.id }.mapNotNull { it.message.body }
    }

    private fun Device.groupSends() = sentFrames.map { it.send }.filter { it.type == EncryptedMessage.Type.SENDER_KEY }

    private fun Device.skdms() = sentFrames.map { it.send }.filter { it.type == EncryptedMessage.Type.SENDER_KEY_DISTRIBUTION }

    @Test
    fun `a group message is one sender-key envelope that every member decrypts`() = runBlocking<Unit> {
        val id = groupOfThree()
        val skdmsBefore = alice.skdms().size
        alice.sendGroupText(id, "standup in 5")
        net.deliverAll()

        val sends = alice.groupSends().filter { it.groupId == id.toByteString() }
        val text = sends.single { WireIds.unpackIds(it.fanoutRecipients).map(Ulid::toString).toSet() == setOf(bob.userId, carol.userId) }
        assertEquals(0, text.recipientDevice)
        assertEquals(id.toByteString(), text.recipient)
        assertEquals(listOf("standup in 5"), bob.texts(id))
        assertEquals(listOf("standup in 5"), carol.texts(id))

        // The chain was already shared: no further SKDM, and a second message is again exactly one envelope.
        alice.sendGroupText(id, "moved to 10")
        net.deliverAll()
        assertEquals(skdmsBefore, alice.skdms().size)
        assertEquals(listOf("standup in 5", "moved to 10"), carol.texts(id))
        assertTrue(bob.failures().isEmpty())
    }

    @Test
    fun `kicking a member rotates the chain and the removed member can no longer read or post`() = runBlocking<Unit> {
        val id = groupOfThree()
        alice.sendGroupText(id, "before")
        net.deliverAll()
        val oldKey = requireNotNull(SenderKeyShareLedger(alice.db.dbMetaDao(), net.clock).load(id)).keyId

        alice.groups.removeMember(id, carol.userId)
        net.deliverAll()
        assertEquals(MemberStatus.REMOVED, carol.db.groupDao().member(id, carol.userId)?.status)
        val share = requireNotNull(SenderKeyShareLedger(alice.db.dbMetaDao(), net.clock).load(id))
        assertTrue("chain rotated", share.keyId != oldKey)
        assertEquals(setOf(bob.address), share.devices)
        val rotatedSkdms = alice.skdms().filter { Ulid.fromBytes(it.recipient.toByteArray()).toString() == carol.userId }
        assertEquals("carol only ever got the original chain", 1, rotatedSkdms.size)

        alice.sendGroupText(id, "after")
        net.deliverAll()
        assertEquals(listOf("before", "after"), bob.texts(id))
        assertEquals(listOf("before"), carol.texts(id))

        // Even if carol obtained the new ciphertext, she cannot open it.
        val after = alice.groupSends().last()
        val stamped = after.toBuilder().clearFanoutRecipients()
            .setSenderUser(Ulid.parse(alice.userId).toByteString())
            .setSenderDevice(1)
            .build()
        assertTrue(!carol.receive(stamped))
        val reason = (carol.opened.last() as Opened.Failed).reason
        assertTrue(reason, reason.startsWith("DECRYPT_") || reason == "SKEY_NOT_MEMBER")

        // And carol's own (still valid) old chain is refused by the remaining members.
        val removed = requireNotNull(carol.db.groupDao().member(id, carol.userId))
        carol.db.groupDao().upsertMembers(listOf(removed.copy(status = MemberStatus.ACTIVE)))
        carol.sendGroupText(id, "let me back in")
        net.deliverAll()
        assertEquals(listOf("before", "after"), bob.texts(id))
        assertTrue(bob.failures().contains("SKEY_NOT_MEMBER"))
    }

    @Test
    fun `an envelope relabelled to another group is rejected`() = runBlocking<Unit> {
        val id = groupOfThree()
        alice.sendGroupText(id, "hi")
        val other = alice.ulids.next()
        alice.outbox.drain()
        val envelope = net.relay.take(bob.address).last { it.type == EncryptedMessage.Type.SENDER_KEY }
        assertTrue(!bob.receive(envelope.toBuilder().setGroupId(other.toByteString()).setRecipient(other.toByteString()).build()))
        assertEquals("SKEY_WRONG_DISTRIBUTION", (bob.opened.last() as Opened.Failed).reason)
        assertTrue(bob.receive(envelope))
    }

    @Test
    fun `a linked device of the sender gets the same fan-out copy`() = runBlocking<Unit> {
        val alice2 = net.device("alice-tablet", userId = alice.userId, deviceId = 2)
        val id = groupOfThree()
        alice.sendGroupText(id, "from phone")
        net.deliverAll()
        val send = alice.groupSends().last()
        assertTrue(alice.userId in WireIds.unpackIds(send.fanoutRecipients).map(Ulid::toString))
        assertEquals(listOf("from phone"), bob.texts(id))
        assertTrue(alice2.opened.any { it is Opened.Decrypted && it.envelope.id == send.id })
    }

    @Test
    fun `the share ledger survives a round trip and ignores corrupt rows`() {
        val share = SenderKeyShareLedger.Share(42, 7, setOf(ProtocolAddress(Ulid.parse("01J00000000000000000000000").toString(), 3)))
        assertEquals(share, SenderKeyShareLedger.decode(SenderKeyShareLedger.encode(share)))
        assertEquals(SenderKeyShareLedger.Share(1, 0, emptySet()), SenderKeyShareLedger.decode("1|0|"))
        assertNull(SenderKeyShareLedger.decode("garbage"))
    }
}
