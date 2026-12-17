package com.aether.core.crypto.transparency

import com.aether.core.common.ConstantTime
import com.aether.core.common.time.Clock
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.device.LinkedDevice
import com.aether.core.crypto.identity.IdentityChangedEvent
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.HmacSha256
import com.aether.core.crypto.primitives.Sha
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class AuditEventType(val code: Int) {
    IDENTITY_KEY_CHANGED(1),
    SAFETY_NUMBER_VERIFIED(2),
    DEVICE_LINKED(3),
    DEVICE_UNLINKED(4),
    KT_VERIFIED(5),
    KT_FAILURE(6),
    ;

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code } ?: throw MalformedDataException("unknown audit event")
    }
}

/** One chained entry. [payload] holds only non-secret metadata (hashed addresses, key fingerprints). */
class AuditEntry(
    val sequence: Long,
    val timestampMillis: Long,
    val type: AuditEventType,
    val payload: ByteArray,
    val previousHash: ByteArray,
    val entryHash: ByteArray,
    val mac: ByteArray,
) {
    fun serialize(): ByteArray = ByteWriter().long(sequence).long(timestampMillis).byte(type.code).bytes(payload)
        .raw(previousHash).raw(entryHash).raw(mac).toByteArray()

    companion object {
        fun deserialize(bytes: ByteArray): AuditEntry = ByteReader(bytes).run {
            AuditEntry(long(), long(), AuditEventType.of(byte()), bytes(MAX_PAYLOAD), raw(32), raw(32), raw(32)).also { expectEnd() }
        }

        const val MAX_PAYLOAD = 4096
    }
}

sealed interface AuditVerification {
    data class Intact(val entries: Int) : AuditVerification

    data class Tampered(val atSequence: Long, val reason: String) : AuditVerification
}

/**
 * Phase 058 — local tamper-evident audit log for key changes and linked-device events.
 * `hash_n = SHA-256(tag || hash_{n-1} || seq || ts || type || payload)` chains every entry to its
 * predecessor; each hash is additionally MACed with a device-local key kept in the hardware-sealed store,
 * and a sealed head record pins the latest sequence so truncation is detected too.
 */
class TamperEvidentAuditLog private constructor(
    private val blobs: SecureBlobStore,
    private val macKey: ByteArray,
    private val clock: Clock,
) {
    private val mutex = Mutex()

    suspend fun append(type: AuditEventType, payload: ByteArray): AuditEntry = mutex.withLock {
        require(payload.size <= AuditEntry.MAX_PAYLOAD) { "audit payload too large" }
        val head = readHead()
        val seq = (head?.first ?: -1L) + 1
        val prev = head?.second ?: GENESIS
        val ts = clock.nowMillis()
        val hash = entryHash(prev, seq, ts, type, payload)
        val entry = AuditEntry(seq, ts, type, payload.copyOf(), prev, hash, HmacSha256.mac(macKey, hash))
        blobs.write(entryName(seq), entry.serialize())
        blobs.write(HEAD, ByteWriter().long(seq).raw(hash).raw(HmacSha256.mac(macKey, HEAD_TAG, hash)).toByteArray())
        entry
    }

    suspend fun entries(): List<AuditEntry> = mutex.withLock {
        blobs.list(ENTRY_PREFIX).mapNotNull { blobs.read(it) }.map(AuditEntry::deserialize).sortedBy { it.sequence }
    }

    suspend fun verify(): AuditVerification {
        val all = try {
            entries()
        } catch (e: MalformedDataException) {
            return AuditVerification.Tampered(-1, "unparseable entry: ${e.message}")
        }
        var prev = GENESIS
        all.forEachIndexed { index, e ->
            checkEntry(index.toLong(), prev, e)?.let { reason -> return AuditVerification.Tampered(index.toLong(), reason) }
            prev = e.entryHash
        }
        val head = mutex.withLock { readHead() }
        val lastSeq = all.lastOrNull()?.sequence ?: -1L
        if ((head?.first ?: -1L) != lastSeq || (head != null && !ConstantTime.equals(head.second, prev))) {
            return AuditVerification.Tampered(lastSeq + 1, "truncated or rolled back")
        }
        return AuditVerification.Intact(all.size)
    }

    private fun checkEntry(expectedSeq: Long, prev: ByteArray, e: AuditEntry): String? = when {
        e.sequence != expectedSeq -> "sequence gap"
        !ConstantTime.equals(e.previousHash, prev) -> "broken chain"
        !ConstantTime.equals(entryHash(prev, e.sequence, e.timestampMillis, e.type, e.payload), e.entryHash) -> "entry modified"
        !HmacSha256.verify(macKey, e.mac, e.entryHash) -> "bad mac"
        else -> null
    }

    // --- Domain helpers (payloads carry no plaintext identifiers) ---

    suspend fun recordIdentityChange(event: IdentityChangedEvent) = append(
        AuditEventType.IDENTITY_KEY_CHANGED,
        ByteWriter().string(event.address.storageKey()).int(event.address.deviceId)
            .raw(Sha.sha256(event.previous.serialize())).raw(Sha.sha256(event.current.serialize())).bool(event.wasVerified).toByteArray(),
    )

    suspend fun recordDeviceLinked(device: LinkedDevice) =
        append(AuditEventType.DEVICE_LINKED, ByteWriter().int(device.deviceId).int(device.registrationId).toByteArray())

    suspend fun recordDeviceUnlinked(deviceId: Int) = append(AuditEventType.DEVICE_UNLINKED, ByteWriter().int(deviceId).toByteArray())

    suspend fun recordKtResult(accountStorageKey: String, result: KtVerification) = when (result) {
        is KtVerification.Verified ->
            append(AuditEventType.KT_VERIFIED, ByteWriter().string(accountStorageKey).long(result.epoch).toByteArray())
        is KtVerification.Failed ->
            append(AuditEventType.KT_FAILURE, ByteWriter().string(accountStorageKey).string(result.reason.name).toByteArray())
    }

    private suspend fun readHead(): Pair<Long, ByteArray>? {
        val bytes = blobs.read(HEAD) ?: return null
        val r = ByteReader(bytes)
        val seq = r.long()
        val hash = r.raw(32)
        val mac = r.raw(32)
        if (!HmacSha256.verify(macKey, mac, HEAD_TAG, hash)) throw MalformedDataException("audit head mac")
        return seq to hash
    }

    private fun entryHash(prev: ByteArray, seq: Long, ts: Long, type: AuditEventType, payload: ByteArray) =
        Sha.sha256(ByteWriter().string(TAG).raw(prev).long(seq).long(ts).byte(type.code).bytes(payload).toByteArray())

    companion object {
        private const val TAG = "Aether_Audit_v1"
        private const val ENTRY_PREFIX = "audit.entry."
        private const val HEAD = "audit.head"
        private const val KEY = "audit.key"
        private val HEAD_TAG = "Aether_Audit_Head".toByteArray()
        private val GENESIS = ByteArray(32)

        private fun entryName(seq: Long) = ENTRY_PREFIX + seq.toString().padStart(19, '0')

        /** Opens (creating the MAC key on first use) the log inside a sealed blob store. */
        suspend fun open(blobs: SecureBlobStore, clock: Clock): TamperEvidentAuditLog {
            val key = blobs.read(KEY) ?: CryptoRandom.bytes(32).also { blobs.write(KEY, it) }
            return TamperEvidentAuditLog(blobs, key, clock)
        }

        suspend fun inMemory(clock: Clock) = open(InMemorySecureBlobStore(), clock)
    }
}
