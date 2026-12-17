package com.aether.core.crypto.identity

import com.aether.core.common.time.Clock
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class Direction { SENDING, RECEIVING }

/** Outcome of recording a peer's identity key. */
enum class IdentityChange { NEW, UNCHANGED, REPLACED }

enum class VerificationStatus { DEFAULT, VERIFIED, UNVERIFIED }

/** What we know about a remote identity. [approved] is false only after a VERIFIED key changed. */
data class RemoteIdentityRecord(
    val identityKey: IdentityKey,
    val status: VerificationStatus,
    val firstSeenMillis: Long,
    val approved: Boolean,
)

/** Emitted when a peer's identity key is replaced ("Your security code with X changed"). */
data class IdentityChangedEvent(
    val address: ProtocolAddress,
    val previous: IdentityKey,
    val current: IdentityKey,
    val wasVerified: Boolean,
    val atMillis: Long,
)

/** Local identity + trust-on-first-use store of remote identities. */
interface IdentityStore {
    val identityChanges: SharedFlow<IdentityChangedEvent>

    suspend fun hasLocalIdentity(): Boolean

    /** Creates (once) the local identity key pair and registration id. Idempotent. */
    suspend fun createLocalIdentity(): IdentityKeyPair

    /**
     * Installs an identity received through device linking (companion devices share the account
     * identity but have their own registration id). Fails if a different identity already exists.
     */
    suspend fun importLocalIdentity(identity: IdentityKeyPair, registrationId: Int)

    /** @throws IllegalStateException if [createLocalIdentity] was never called. */
    suspend fun getIdentityKeyPair(): IdentityKeyPair

    suspend fun getLocalRegistrationId(): Int

    suspend fun saveIdentity(address: ProtocolAddress, identityKey: IdentityKey): IdentityChange

    suspend fun getIdentity(address: ProtocolAddress): RemoteIdentityRecord?

    suspend fun isTrustedIdentity(address: ProtocolAddress, identityKey: IdentityKey, direction: Direction): Boolean

    /** Marks the given key as verified (safety number compared) or back to default. */
    suspend fun setVerified(address: ProtocolAddress, identityKey: IdentityKey, verified: Boolean)

    /** User acknowledged a changed key ("Accept new safety number"). */
    suspend fun approve(address: ProtocolAddress, identityKey: IdentityKey)
}

/**
 * Phase 043 — [IdentityStore] persisted in a [SecureBlobStore]: hardware-sealed files in production
 * ([com.aether.core.crypto.keystore.EncryptedFileBlobStore]) or memory in tests ([inMemory]).
 */
class PersistentIdentityStore(
    private val blobs: SecureBlobStore,
    private val clock: Clock,
    private val random: SecureRandom = SecureRandom(),
) : IdentityStore {
    private val mutex = Mutex()
    private var cachedLocal: Pair<IdentityKeyPair, Int>? = null
    private val changes = MutableSharedFlow<IdentityChangedEvent>(extraBufferCapacity = 64)

    override val identityChanges: SharedFlow<IdentityChangedEvent> = changes.asSharedFlow()

    override suspend fun hasLocalIdentity(): Boolean = mutex.withLock { loadLocal() != null }

    override suspend fun createLocalIdentity(): IdentityKeyPair = mutex.withLock {
        loadLocal()?.let { return@withLock it.first }
        val pair = IdentityKeyPair.generate(random)
        val regId = PreKeyGenerator(random).registrationId()
        blobs.write(LOCAL, ByteWriter().byte(VERSION).bytes(pair.serialize()).int(regId).toByteArray())
        cachedLocal = pair to regId
        pair
    }

    override suspend fun importLocalIdentity(identity: IdentityKeyPair, registrationId: Int) = mutex.withLock {
        val existing = loadLocal()
        if (existing != null) {
            check(existing.first.publicKey == identity.publicKey) { "a different local identity already exists" }
            return@withLock
        }
        require(registrationId in 1..PreKeyGenerator.MAX_REGISTRATION_ID) { "invalid registration id" }
        blobs.write(LOCAL, ByteWriter().byte(VERSION).bytes(identity.serialize()).int(registrationId).toByteArray())
        cachedLocal = IdentityKeyPair.deserialize(identity.serialize()) to registrationId
    }

    override suspend fun getIdentityKeyPair(): IdentityKeyPair = mutex.withLock {
        checkNotNull(loadLocal()) { "local identity not created" }.first
    }

    override suspend fun getLocalRegistrationId(): Int = mutex.withLock {
        checkNotNull(loadLocal()) { "local identity not created" }.second
    }

    override suspend fun saveIdentity(address: ProtocolAddress, identityKey: IdentityKey): IdentityChange {
        val (change, event) = mutex.withLock {
            val existing = readRemote(address)
            when {
                existing == null -> {
                    writeRemote(address, RemoteIdentityRecord(identityKey, VerificationStatus.DEFAULT, clock.nowMillis(), approved = true))
                    IdentityChange.NEW to null
                }
                existing.identityKey == identityKey -> IdentityChange.UNCHANGED to null
                else -> {
                    val wasVerified = existing.status == VerificationStatus.VERIFIED
                    val record = RemoteIdentityRecord(
                        identityKey = identityKey,
                        status = if (wasVerified) VerificationStatus.UNVERIFIED else VerificationStatus.DEFAULT,
                        firstSeenMillis = clock.nowMillis(),
                        approved = !wasVerified,
                    )
                    writeRemote(address, record)
                    val event = IdentityChangedEvent(address, existing.identityKey, identityKey, wasVerified, clock.nowMillis())
                    IdentityChange.REPLACED to event
                }
            }
        }
        event?.let { changes.emit(it) }
        return change
    }

    override suspend fun getIdentity(address: ProtocolAddress): RemoteIdentityRecord? = mutex.withLock { readRemote(address) }

    override suspend fun isTrustedIdentity(address: ProtocolAddress, identityKey: IdentityKey, direction: Direction): Boolean =
        mutex.withLock {
            val existing = readRemote(address) ?: return@withLock true
            when (direction) {
                Direction.RECEIVING -> true
                Direction.SENDING -> existing.identityKey == identityKey && existing.approved
            }
        }

    override suspend fun setVerified(address: ProtocolAddress, identityKey: IdentityKey, verified: Boolean) = mutex.withLock {
        val existing = readRemote(address)
        val status = if (verified) VerificationStatus.VERIFIED else VerificationStatus.DEFAULT
        writeRemote(
            address,
            RemoteIdentityRecord(identityKey, status, existing?.firstSeenMillis ?: clock.nowMillis(), approved = true),
        )
    }

    override suspend fun approve(address: ProtocolAddress, identityKey: IdentityKey) = mutex.withLock {
        val existing = readRemote(address) ?: return@withLock
        if (existing.identityKey == identityKey) writeRemote(address, existing.copy(approved = true))
    }

    private suspend fun loadLocal(): Pair<IdentityKeyPair, Int>? {
        cachedLocal?.let { return it }
        val bytes = blobs.read(LOCAL) ?: return null
        val r = ByteReader(bytes)
        if (r.byte() != VERSION) throw MalformedDataException("local identity version")
        val pair = IdentityKeyPair.deserialize(r.bytes()) to r.int()
        r.expectEnd()
        cachedLocal = pair
        return pair
    }

    private suspend fun readRemote(address: ProtocolAddress): RemoteIdentityRecord? {
        val bytes = blobs.read(REMOTE_PREFIX + address.storageKey()) ?: return null
        val r = ByteReader(bytes)
        if (r.byte() != VERSION) throw MalformedDataException("remote identity version")
        return RemoteIdentityRecord(
            identityKey = IdentityKey.deserialize(r.raw(IdentityKey.SERIALIZED_BYTES)),
            status = VerificationStatus.entries[r.byte().coerceAtMost(VerificationStatus.entries.size - 1)],
            firstSeenMillis = r.long(),
            approved = r.bool(),
        ).also { r.expectEnd() }
    }

    private suspend fun writeRemote(address: ProtocolAddress, record: RemoteIdentityRecord) {
        blobs.write(
            REMOTE_PREFIX + address.storageKey(),
            ByteWriter().byte(VERSION).raw(record.identityKey.serialize()).byte(record.status.ordinal)
                .long(record.firstSeenMillis).bool(record.approved).toByteArray(),
        )
    }

    companion object {
        private const val VERSION = 1
        private const val LOCAL = "identity.local"
        private const val REMOTE_PREFIX = "identity.remote."

        fun inMemory(clock: Clock, random: SecureRandom = SecureRandom()) =
            PersistentIdentityStore(InMemorySecureBlobStore(), clock, random)
    }
}
