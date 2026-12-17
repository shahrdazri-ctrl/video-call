package com.aether.core.crypto.identity

import com.aether.core.common.time.Clock
import java.security.SecureRandom

/** Public material generated for upload after bootstrap or replenishment. */
class GeneratedPreKeys(
    val signedPreKey: SignedPreKeyRecord?,
    val oneTimePreKeys: List<OneTimePreKeyRecord>,
    val kyberPreKeys: List<KyberPreKeyRecord>,
    val lastResortKyberPreKey: KyberPreKeyRecord?,
)

/**
 * Phase 043 — first-run key material: identity key pair, registration id, one signed prekey,
 * 100 one-time X25519 prekeys, 100 one-time ML-KEM-768 prekeys and one last-resort ML-KEM prekey.
 */
class LocalKeyBootstrapper(
    private val identityStore: IdentityStore,
    private val preKeyStore: PreKeyStore,
    private val clock: Clock,
    random: SecureRandom = SecureRandom(),
) {
    private val generator = PreKeyGenerator(random)

    suspend fun bootstrap(oneTimeCount: Int = PreKeyGenerator.ONE_TIME_BATCH): GeneratedPreKeys {
        val identity = identityStore.createLocalIdentity()
        val signed = generateSignedPreKey(identity)
        val lastResort = generateLastResortKyberPreKey(identity)
        return GeneratedPreKeys(signed, generateOneTimePreKeys(oneTimeCount), generateKyberPreKeys(identity, oneTimeCount), lastResort)
    }

    suspend fun generateSignedPreKey(identity: IdentityKeyPair): SignedPreKeyRecord {
        val id = preKeyStore.allocateIds(PreKeyStore.IdSpace.SIGNED, 1)
        return generator.signedPreKey(identity, id, clock.nowMillis()).also { preKeyStore.storeSignedPreKey(it) }
    }

    suspend fun generateOneTimePreKeys(count: Int): List<OneTimePreKeyRecord> {
        val start = preKeyStore.allocateIds(PreKeyStore.IdSpace.ONE_TIME, count)
        return generator.oneTimePreKeys(start, count).also { preKeyStore.storeOneTimePreKeys(it) }
    }

    suspend fun generateKyberPreKeys(identity: IdentityKeyPair, count: Int): List<KyberPreKeyRecord> {
        val start = preKeyStore.allocateIds(PreKeyStore.IdSpace.KYBER, count)
        return generator.kyberPreKeys(identity, start, count, clock.nowMillis()).also { preKeyStore.storeKyberPreKeys(it) }
    }

    suspend fun generateLastResortKyberPreKey(identity: IdentityKeyPair): KyberPreKeyRecord {
        val id = preKeyStore.allocateIds(PreKeyStore.IdSpace.KYBER, 1)
        return generator.kyberPreKey(identity, id, clock.nowMillis(), lastResort = true).also { preKeyStore.storeKyberPreKeys(listOf(it)) }
    }
}
