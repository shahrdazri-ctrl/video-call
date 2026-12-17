package com.aether.core.crypto.session

import com.aether.core.common.toHex
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.core.crypto.primitives.Sha

/** Persistence for [SessionRecord]s. [storeSession] must be atomic (all-or-nothing). */
interface SessionStore {
    suspend fun loadSession(address: ProtocolAddress): SessionRecord?

    suspend fun storeSession(address: ProtocolAddress, record: SessionRecord)

    suspend fun deleteSession(address: ProtocolAddress)

    /** Device ids with a session for account [name] (multi-device fan-out). */
    suspend fun deviceIds(name: String): List<Int>
}

/** Phase 046 — [SessionStore] over a [SecureBlobStore] (hardware-sealed files in production). */
class PersistentSessionStore(private val blobs: SecureBlobStore) : SessionStore {
    override suspend fun loadSession(address: ProtocolAddress): SessionRecord? =
        blobs.read(blobName(address))?.let(SessionRecord::deserialize)

    override suspend fun storeSession(address: ProtocolAddress, record: SessionRecord) = blobs.write(blobName(address), record.serialize())

    override suspend fun deleteSession(address: ProtocolAddress) = blobs.delete(blobName(address))

    override suspend fun deviceIds(name: String): List<Int> =
        blobs.list(prefix(name)).mapNotNull { it.substringAfterLast('.').toIntOrNull() }.sorted()

    private fun prefix(name: String) = "session.${Sha.sha256(name.toByteArray()).copyOf(16).toHex()}."

    private fun blobName(address: ProtocolAddress) = prefix(address.name) + address.deviceId

    companion object {
        fun inMemory() = PersistentSessionStore(InMemorySecureBlobStore())
    }
}
