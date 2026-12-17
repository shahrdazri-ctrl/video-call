package com.aether.core.crypto.pqxdh

import com.aether.core.crypto.InvalidPreKeyException
import com.aether.core.crypto.identity.IdentityStore
import com.aether.core.crypto.identity.PreKeyStore

/**
 * Assembles a [PreKeyBundle] from the local stores: newest signed prekey, the lowest-id one-time
 * prekey (if any) and a one-time PQ prekey, falling back to the last-resort PQ prekey. Used for
 * device linking (the primary hands a bundle to a companion directly) and for upload verification.
 */
class PreKeyBundleFactory(private val identityStore: IdentityStore, private val preKeyStore: PreKeyStore) {
    suspend fun create(deviceId: Int, excludeOneTimeIds: Set<Int> = emptySet()): PreKeyBundle {
        val identity = identityStore.getIdentityKeyPair()
        val spk = preKeyStore.loadSignedPreKeys().maxByOrNull { it.timestampMillis } ?: throw InvalidPreKeyException("no signed prekey")
        val kyberAll = preKeyStore.loadKyberPreKeys()
        val kyber = kyberAll.filter { !it.lastResort }.minByOrNull { it.id }
            ?: kyberAll.firstOrNull { it.lastResort }
            ?: throw InvalidPreKeyException("no kyber prekey")
        val opk = preKeyStore.loadOneTimePreKeys().filter { it.id !in excludeOneTimeIds }.minByOrNull { it.id }
        return PreKeyBundle(
            registrationId = identityStore.getLocalRegistrationId(),
            deviceId = deviceId,
            identityKey = identity.publicKey,
            signedPreKeyId = spk.id,
            signedPreKey = spk.keyPair.publicKey,
            signedPreKeySignature = spk.signature,
            oneTimePreKeyId = opk?.id,
            oneTimePreKey = opk?.keyPair?.publicKey,
            kyberPreKeyId = kyber.id,
            kyberPreKey = kyber.keyPair.publicKey,
            kyberPreKeySignature = kyber.signature,
        )
    }
}
