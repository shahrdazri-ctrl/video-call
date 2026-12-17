package com.aether.core.sync.groups

import com.aether.core.common.id.Ulid
import com.aether.core.crypto.group.GroupCipher
import com.aether.core.crypto.group.GroupSessionCoordinator
import com.aether.core.crypto.group.PersistentSenderKeyStore
import com.aether.core.crypto.identity.LocalKeyBootstrapper
import com.aether.core.crypto.identity.PersistentIdentityStore
import com.aether.core.crypto.identity.PersistentPreKeyStore
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import com.aether.core.crypto.session.PersistentSessionStore
import com.aether.core.crypto.session.SessionManager
import com.aether.core.database.entity.DeviceEntity
import com.aether.core.database.entity.UserEntity
import com.aether.core.proto.WireIds
import com.aether.core.proto.wire.Content
import com.aether.core.proto.wire.EncryptedMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Phase 110 scale check: a full 1,024-member group (owner + 1,023 members). Members are lightweight (crypto stores
 * only, no database) so the test exercises the real sealing, relay fan-out rules and decryption at full size.
 */
@RunWith(RobolectricTestRunner::class)
class LargeGroupFanOutTest {
    private val net = GroupNetwork()
    private val owner = net.device("owner")

    private inner class Member(val address: ProtocolAddress) {
        private val blobs = InMemorySecureBlobStore()
        val identity = PersistentIdentityStore(blobs, net.clock)
        val preKeys = PersistentPreKeyStore(blobs)
        val sessions = SessionManager(identity, preKeys, PersistentSessionStore(blobs), net.clock)
        private val cipher = GroupCipher(PersistentSenderKeyStore.inMemory(), address)
        private val coordinator = GroupSessionCoordinator(cipher, sessions)
        val texts = mutableListOf<String>()
        var undecryptable = 0

        suspend fun drain() {
            net.relay.take(address).forEach { envelope ->
                when (envelope.type) {
                    EncryptedMessage.Type.SENDER_KEY_DISTRIBUTION -> coordinator.receiveDistribution(
                        owner.address,
                        envelope.ciphertext.toByteArray(),
                    )
                    EncryptedMessage.Type.SENDER_KEY -> runCatching { cipher.decrypt(owner.address, envelope.ciphertext.toByteArray()) }
                        .onSuccess { texts += Content.parseFrom(testCompressor.decode(it)).text }
                        .onFailure { undecryptable++ }
                    else -> Unit
                }
            }
        }
    }

    @Test
    fun `a 1024-member group sends one constant-size ciphertext and rotates for 1022 after a kick`() = runBlocking<Unit> {
        val members = List(GroupLimits.MAX_MEMBERS - 1) { Member(ProtocolAddress(owner.ulids.next().toString(), 1)) }
        val now = net.now()
        owner.db.userDao().upsertAll(
            members.map { UserEntity(id = it.address.name, displayName = "m", isContact = true, createdAt = now, updatedAt = now) },
        )
        owner.db.deviceDao().upsertAll(
            members.map { DeviceEntity(userId = it.address.name, deviceId = 1, registrationId = 1, linkedAt = now) },
        )
        members.forEach { m ->
            LocalKeyBootstrapper(m.identity, m.preKeys, net.clock).bootstrap(1)
            net.relay.register(m.address)
            owner.connect(m.address, m.sessions, m.identity, m.preKeys)
        }

        val id = owner.groups.createGroup(NewGroup("Everyone", null, members.map { it.address.name }))
        assertEquals(GroupLimits.MAX_MEMBERS, owner.db.groupDao().get(id)?.memberCount)
        owner.sendGroupText(id, "hello 1024")
        owner.outbox.drain()
        members.forEach { it.drain() }

        val first = owner.sentFrames.map { it.send }.filter { it.type == EncryptedMessage.Type.SENDER_KEY }
        assertEquals("one ciphertext for the whole group", 1, first.size)
        assertEquals(members.size, WireIds.unpackIds(first.single().fanoutRecipients).size)
        assertEquals(members.size, owner.sentFrames.count { it.send.type == EncryptedMessage.Type.SENDER_KEY_DISTRIBUTION })
        assertTrue(members.all { it.texts == listOf("hello 1024") })

        // The ciphertext is one Sender-Key message of a short text, independent of the 1,023 recipients.
        assertTrue(first.single().ciphertext.size() < 200)

        // Kick one member: exactly the 1,022 remaining devices receive the rotated chain, and only they can read.
        val kicked = members.last()
        owner.groups.removeMember(id, kicked.address.name)
        owner.outbox.drain()
        members.forEach { it.drain() }
        owner.sendGroupText(id, "after kick")
        owner.outbox.drain()
        members.forEach { it.drain() }
        val skdms = owner.sentFrames.map { it.send }.filter { it.type == EncryptedMessage.Type.SENDER_KEY_DISTRIBUTION }
        assertEquals("initial distribution + rotation to the remaining 1,022", members.size * 2 - 1, skdms.size)
        assertEquals(1, skdms.count { Ulid.fromBytes(it.recipient.toByteArray()).toString() == kicked.address.name })
        assertTrue(members.dropLast(1).all { it.texts.last() == "after kick" })
        assertEquals(listOf("hello 1024"), kicked.texts)
    }
}
