package com.aether.core.crypto.prekey

import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.crypto.identity.IdentityStore
import com.aether.core.crypto.identity.KyberPreKeyRecord
import com.aether.core.crypto.identity.LocalKeyBootstrapper
import com.aether.core.crypto.identity.OneTimePreKeyRecord
import com.aether.core.crypto.identity.PreKeyGenerator
import com.aether.core.crypto.identity.PreKeyStore
import com.aether.core.crypto.identity.SignedPreKeyRecord
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ReplenishPolicy(
    val minOneTimeKeys: Int = 25,
    val batchSize: Int = PreKeyGenerator.ONE_TIME_BATCH,
    val signedPreKeyMaxAgeMillis: Long = TimeUnit.DAYS.toMillis(7),
    /** Old signed / last-resort keys are kept this long to decrypt delayed PreKey messages. */
    val retiredKeyGraceMillis: Long = TimeUnit.DAYS.toMillis(30),
)

data class ReplenishOutcome(
    val uploadedOneTimeKeys: Int,
    val uploadedKyberKeys: Int,
    val rotatedSignedPreKey: Boolean,
    val prunedKeys: Int,
) {
    val didWork: Boolean get() = uploadedOneTimeKeys > 0 || uploadedKyberKeys > 0 || rotatedSignedPreKey
}

/**
 * Phase 047 — keeps the server stocked: when the server reports fewer than [ReplenishPolicy.minOneTimeKeys]
 * one-time (X25519 or ML-KEM) prekeys, or the signed prekey is older than 7 days (or the server lost it),
 * fresh keys are generated, signed with the identity key, persisted locally and uploaded.
 */
class PreKeyReplenisher(
    private val identityStore: IdentityStore,
    private val preKeyStore: PreKeyStore,
    private val api: PreKeyServerApi,
    private val clock: Clock,
    random: SecureRandom = SecureRandom(),
    private val policy: ReplenishPolicy = ReplenishPolicy(),
) {
    private val keys = LocalKeyBootstrapper(identityStore, preKeyStore, clock, random)
    private val mutex = Mutex()

    suspend fun replenishIfNeeded(): ReplenishOutcome = mutex.withLock {
        val identity = identityStore.createLocalIdentity()
        val status = api.getPreKeyStatus()
        val now = clock.nowMillis()
        val currentSpk = preKeyStore.loadSignedPreKeys().maxByOrNull { it.timestampMillis }
        val spkExpired = currentSpk == null || now - currentSpk.timestampMillis > policy.signedPreKeyMaxAgeMillis
        val serverMissingSpk = currentSpk != null && status.signedPreKeyId != currentSpk.id

        val newSpk: SignedPreKeyRecord? = if (spkExpired) keys.generateSignedPreKey(identity) else null
        val newLastResort: KyberPreKeyRecord? = if (spkExpired) keys.generateLastResortKyberPreKey(identity) else null
        val oneTime: List<OneTimePreKeyRecord> = if (status.oneTimePreKeyCount < policy.minOneTimeKeys) {
            keys.generateOneTimePreKeys(policy.batchSize)
        } else {
            emptyList()
        }
        val kyber: List<KyberPreKeyRecord> = if (status.kyberOneTimePreKeyCount < policy.minOneTimeKeys) {
            keys.generateKyberPreKeys(identity, policy.batchSize)
        } else {
            emptyList()
        }

        val upload = PreKeyUpload(
            identityKey = identity.publicKey,
            signedPreKey = (newSpk ?: currentSpk.takeIf { serverMissingSpk })?.let(PreKeyUpload::signed),
            oneTimePreKeys = oneTime.map(PreKeyUpload::oneTime),
            kyberPreKeys = kyber.map(PreKeyUpload::kyber),
            lastResortKyberPreKey = newLastResort?.let(PreKeyUpload::kyber),
            identityAgreementSignature = PreKeyUpload.agreementSignature(identity),
        )
        if (upload.isEmpty) return@withLock ReplenishOutcome(0, 0, rotatedSignedPreKey = false, prunedKeys = 0)
        try {
            api.uploadPreKeys(upload)
        } catch (e: CancellationException) {
            rollback(newSpk, newLastResort, oneTime, kyber)
            throw e
        } catch (e: Exception) {
            rollback(newSpk, newLastResort, oneTime, kyber)
            throw e
        }
        val pruned = if (newSpk != null) pruneRetired(now, newSpk.id, newLastResort?.id) else 0
        SafeLogger.i(TAG) { "prekeys uploaded: oneTime=${oneTime.size} kyber=${kyber.size} rotated=${newSpk != null} pruned=$pruned" }
        ReplenishOutcome(oneTime.size, kyber.size, newSpk != null, pruned)
    }

    /** Never leave never-uploaded private keys behind. */
    private suspend fun rollback(
        spk: SignedPreKeyRecord?,
        lastResort: KyberPreKeyRecord?,
        oneTime: List<OneTimePreKeyRecord>,
        kyber: List<KyberPreKeyRecord>,
    ) {
        spk?.let { preKeyStore.removeSignedPreKey(it.id) }
        lastResort?.let { preKeyStore.removeKyberPreKey(it.id) }
        oneTime.forEach { preKeyStore.removeOneTimePreKey(it.id) }
        kyber.forEach { preKeyStore.removeKyberPreKey(it.id) }
    }

    private suspend fun pruneRetired(now: Long, currentSpkId: Int, currentLastResortId: Int?): Int {
        var pruned = 0
        preKeyStore.loadSignedPreKeys()
            .filter { it.id != currentSpkId && now - it.timestampMillis > policy.retiredKeyGraceMillis }
            .forEach {
                preKeyStore.removeSignedPreKey(it.id)
                pruned++
            }
        preKeyStore.loadKyberPreKeys()
            .filter { it.lastResort && it.id != currentLastResortId && now - it.timestampMillis > policy.retiredKeyGraceMillis }
            .forEach {
                preKeyStore.removeKyberPreKey(it.id)
                pruned++
            }
        return pruned
    }

    private companion object {
        const val TAG = "PreKeyReplenisher"
    }
}
