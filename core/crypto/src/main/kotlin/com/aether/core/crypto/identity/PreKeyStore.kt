package com.aether.core.crypto.identity

import com.aether.core.crypto.InvalidPreKeyException
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import java.security.SecureRandom
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Storage for signed, one-time and post-quantum prekeys (private halves; encrypted at rest). */
interface PreKeyStore {
    suspend fun storeSignedPreKey(record: SignedPreKeyRecord)

    /** @throws InvalidPreKeyException if unknown. */
    suspend fun loadSignedPreKey(id: Int): SignedPreKeyRecord

    suspend fun loadSignedPreKeys(): List<SignedPreKeyRecord>

    suspend fun removeSignedPreKey(id: Int)

    suspend fun storeOneTimePreKeys(records: List<OneTimePreKeyRecord>)

    /** @throws InvalidPreKeyException if unknown/consumed. */
    suspend fun loadOneTimePreKey(id: Int): OneTimePreKeyRecord

    suspend fun removeOneTimePreKey(id: Int)

    suspend fun loadOneTimePreKeys(): List<OneTimePreKeyRecord>

    suspend fun oneTimePreKeyCount(): Int

    suspend fun storeKyberPreKeys(records: List<KyberPreKeyRecord>)

    suspend fun loadKyberPreKey(id: Int): KyberPreKeyRecord

    suspend fun loadKyberPreKeys(): List<KyberPreKeyRecord>

    /** Deletes one-time PQ prekeys after use; last-resort keys are kept. */
    suspend fun markKyberPreKeyUsed(id: Int)

    suspend fun removeKyberPreKey(id: Int)

    /** Reserves [count] consecutive ids in the given id space; returns the first. */
    suspend fun allocateIds(space: IdSpace, count: Int): Int

    enum class IdSpace { SIGNED, ONE_TIME, KYBER }
}

/** Phase 043 — [PreKeyStore] over a [SecureBlobStore] (one sealed blob per record). */
class PersistentPreKeyStore(
    private val blobs: SecureBlobStore,
    private val random: SecureRandom = SecureRandom(),
) : PreKeyStore {
    private val mutex = Mutex()

    override suspend fun storeSignedPreKey(record: SignedPreKeyRecord) = blobs.write(SPK + record.id, record.serialize())

    override suspend fun loadSignedPreKey(id: Int): SignedPreKeyRecord =
        SignedPreKeyRecord.deserialize(blobs.read(SPK + id) ?: throw InvalidPreKeyException("unknown signed prekey"))

    override suspend fun loadSignedPreKeys(): List<SignedPreKeyRecord> =
        blobs.list(SPK).mapNotNull { blobs.read(it) }.map(SignedPreKeyRecord::deserialize).sortedBy { it.timestampMillis }

    override suspend fun removeSignedPreKey(id: Int) = blobs.delete(SPK + id)

    override suspend fun storeOneTimePreKeys(records: List<OneTimePreKeyRecord>) =
        records.forEach { blobs.write(OPK + it.id, it.serialize()) }

    override suspend fun loadOneTimePreKey(id: Int): OneTimePreKeyRecord =
        OneTimePreKeyRecord.deserialize(blobs.read(OPK + id) ?: throw InvalidPreKeyException("unknown one-time prekey"))

    override suspend fun removeOneTimePreKey(id: Int) = blobs.delete(OPK + id)

    override suspend fun loadOneTimePreKeys(): List<OneTimePreKeyRecord> =
        blobs.list(OPK).mapNotNull { blobs.read(it) }.map(OneTimePreKeyRecord::deserialize)

    override suspend fun oneTimePreKeyCount(): Int = blobs.list(OPK).size

    override suspend fun storeKyberPreKeys(records: List<KyberPreKeyRecord>) =
        records.forEach { blobs.write(KPK + it.id, it.serialize()) }

    override suspend fun loadKyberPreKey(id: Int): KyberPreKeyRecord =
        KyberPreKeyRecord.deserialize(blobs.read(KPK + id) ?: throw InvalidPreKeyException("unknown kyber prekey"))

    override suspend fun loadKyberPreKeys(): List<KyberPreKeyRecord> =
        blobs.list(KPK).mapNotNull { blobs.read(it) }.map(KyberPreKeyRecord::deserialize)

    override suspend fun markKyberPreKeyUsed(id: Int) {
        val record = loadKyberPreKey(id)
        if (!record.lastResort) blobs.delete(KPK + id)
    }

    override suspend fun removeKyberPreKey(id: Int) = blobs.delete(KPK + id)

    override suspend fun allocateIds(space: PreKeyStore.IdSpace, count: Int): Int = mutex.withLock {
        require(count in 1..PreKeyGenerator.MAX_ID) { "invalid id count" }
        val meta = blobs.read(META)?.let { bytes -> ByteReader(bytes).run { IntArray(3) { int() } } }
            ?: IntArray(3) { random.nextInt(PreKeyGenerator.MAX_ID) + 1 }
        val first = meta[space.ordinal]
        meta[space.ordinal] = PreKeyGenerator.wrapId(first + count)
        blobs.write(META, ByteWriter().int(meta[0]).int(meta[1]).int(meta[2]).toByteArray())
        first
    }

    companion object {
        private const val SPK = "prekey.signed."
        private const val OPK = "prekey.onetime."
        private const val KPK = "prekey.kyber."
        private const val META = "prekey.meta"

        fun inMemory(random: SecureRandom = SecureRandom()) = PersistentPreKeyStore(InMemorySecureBlobStore(), random)
    }
}
