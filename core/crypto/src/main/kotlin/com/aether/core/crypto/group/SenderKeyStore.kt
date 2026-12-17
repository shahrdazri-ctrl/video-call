package com.aether.core.crypto.group

import com.aether.core.common.toHex
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.core.crypto.primitives.Sha
import java.util.UUID

interface SenderKeyStore {
    suspend fun loadSenderKey(sender: ProtocolAddress, distributionId: UUID): SenderKeyRecord?

    suspend fun storeSenderKey(sender: ProtocolAddress, distributionId: UUID, record: SenderKeyRecord)

    suspend fun deleteSenderKey(sender: ProtocolAddress, distributionId: UUID)
}

/** Phase 048 — [SenderKeyStore] over a sealed [SecureBlobStore]. */
class PersistentSenderKeyStore(private val blobs: SecureBlobStore) : SenderKeyStore {
    override suspend fun loadSenderKey(sender: ProtocolAddress, distributionId: UUID) =
        blobs.read(name(sender, distributionId))?.let(SenderKeyRecord::deserialize)

    override suspend fun storeSenderKey(sender: ProtocolAddress, distributionId: UUID, record: SenderKeyRecord) =
        blobs.write(name(sender, distributionId), record.serialize())

    override suspend fun deleteSenderKey(sender: ProtocolAddress, distributionId: UUID) = blobs.delete(name(sender, distributionId))

    private fun name(sender: ProtocolAddress, distributionId: UUID) =
        "senderkey." + Sha.sha256(sender.serialize(), distributionId.toBytes()).copyOf(16).toHex()

    companion object {
        fun inMemory() = PersistentSenderKeyStore(InMemorySecureBlobStore())
    }
}
