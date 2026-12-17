package com.aether.core.crypto.group

import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.crypto.session.CiphertextMessage
import com.aether.core.crypto.session.SessionManager
import java.util.UUID

/** A pairwise-encrypted SKDM destined for one member device. */
class SenderKeyFanOut(val recipient: ProtocolAddress, val message: CiphertextMessage)

/** Why the membership changed; every variant triggers an epoch rotation of our sender key. */
enum class MembershipChange { MEMBER_ADDED, MEMBER_REMOVED, MEMBER_LEFT }

/**
 * Phase 048 — glues [GroupCipher] to pairwise sessions: SKDMs travel only inside 1:1 Double Ratchet
 * sessions, and any membership change rotates our chain (new epoch) and redistributes it to the
 * remaining members, while departed members' chains are deleted locally — so a removed member can
 * neither read new traffic nor inject messages that we would accept.
 */
class GroupSessionCoordinator(
    private val groupCipher: GroupCipher,
    private val sessions: SessionManager,
) {
    /** Sends our current chain to [members] (e.g. new group, or members who reported a missing key). */
    suspend fun distribute(distributionId: UUID, members: Collection<ProtocolAddress>): List<SenderKeyFanOut> {
        checkSize(members)
        val skdm = groupCipher.createDistributionMessage(distributionId).serialize()
        return members.map { SenderKeyFanOut(it, sessions.encrypt(it, skdm)) }
    }

    /** Rotates our sender key after a membership change and distributes it to [remainingMembers]. */
    suspend fun onMembershipChanged(
        distributionId: UUID,
        change: MembershipChange,
        departed: Collection<ProtocolAddress>,
        remainingMembers: Collection<ProtocolAddress>,
    ): List<SenderKeyFanOut> {
        checkSize(remainingMembers)
        if (change != MembershipChange.MEMBER_ADDED) departed.forEach { groupCipher.forgetSender(it, distributionId) }
        val skdm = groupCipher.rotate(distributionId).serialize()
        return remainingMembers.map { SenderKeyFanOut(it, sessions.encrypt(it, skdm)) }
    }

    /** Handles an SKDM received over the pairwise session with [sender]. */
    suspend fun receiveDistribution(sender: ProtocolAddress, pairwiseMessage: ByteArray) {
        val skdm = SenderKeyDistributionMessage.deserialize(sessions.decrypt(sender, pairwiseMessage))
        groupCipher.processDistributionMessage(sender, skdm)
    }

    private fun checkSize(members: Collection<ProtocolAddress>) {
        require(members.map { it.name }.distinct().size < MAX_GROUP_MEMBERS) { "group exceeds $MAX_GROUP_MEMBERS members" }
    }

    companion object {
        const val MAX_GROUP_MEMBERS = 1024
    }
}
