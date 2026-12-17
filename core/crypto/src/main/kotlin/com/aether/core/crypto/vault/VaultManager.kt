package com.aether.core.crypto.vault

import com.aether.core.common.ConstantTime
import com.aether.core.common.time.Clock
import com.aether.core.common.toHex
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.core.crypto.primitives.Argon2Params
import com.aether.core.crypto.primitives.Argon2id
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.Hkdf
import com.aether.core.crypto.primitives.HmacSha256
import com.aether.core.crypto.primitives.wipeAll
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** PIN → 64-byte stretched secret. Argon2id in production; injectable for counting/cost in tests. */
fun interface VaultKdf {
    fun derive(pin: ByteArray, salt: ByteArray): ByteArray

    companion object {
        fun argon2id(params: Argon2Params = Argon2Params.INTERACTIVE.copy(outputLength = 64)) =
            VaultKdf { pin, salt -> Argon2id.derive(pin, salt, params.copy(outputLength = 64)) }
    }
}

/** Opaque handle of an unlocked profile space. Nothing here says whether it is the real or decoy vault. */
@JvmInline
value class ProfileId(val value: String)

/** Keys for one unlocked profile; [profileKey] encrypts that profile's vault database/folders. */
class ProfileSession internal constructor(val profileId: ProfileId, val profileKey: ByteArray, internal val slotIndex: Int) {
    fun close() = wipeAll(profileKey)

    override fun toString() = "ProfileSession(${profileId.value.take(6)}…, key=[REDACTED])"
}

sealed interface VaultState {
    data object NotConfigured : VaultState

    data object Locked : VaultState

    /** The only thing observers learn: *some* profile is open. */
    data class Unlocked(val profileId: ProfileId) : VaultState
}

sealed interface VaultUnlockResult {
    class Unlocked(val session: ProfileSession) : VaultUnlockResult

    data class Failed(val retryAfterMillis: Long) : VaultUnlockResult
}

/**
 * Phase 054 — Hidden Vault with a decoy PIN.
 *
 * The config always holds exactly [SLOTS] slots `(salt, profileId, verifier)` in random order; an unused
 * decoy slot is filled with random bytes and is indistinguishable from a real one. Every unlock attempt
 * runs the KDF against *both* slots and compares both verifiers in constant time, so the real PIN, the
 * decoy PIN and a wrong PIN execute the same code path with the same cost and produce the same output
 * shape. Each slot's 32-byte profile key is derived from its own PIN:
 * `profileKey = HKDF(Argon2id(pin, salt), salt = profileId, "Aether_Vault_ProfileKey")`.
 */
class VaultManager(
    private val store: SecureBlobStore,
    private val clock: Clock,
    private val kdf: VaultKdf = VaultKdf.argon2id(),
    private val random: SecureRandom = CryptoRandom.secure,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow<VaultState>(VaultState.Locked)
    val state: StateFlow<VaultState> = _state.asStateFlow()

    private class Slot(val salt: ByteArray, val profileId: ByteArray, val verifier: ByteArray)

    private class Config(val slots: List<Slot>, val failedAttempts: Int, val lockedUntilMillis: Long)

    suspend fun refreshState() = mutex.withLock {
        val configured = load() != null
        _state.value = when {
            !configured -> VaultState.NotConfigured
            _state.value == VaultState.NotConfigured -> VaultState.Locked
            else -> _state.value
        }
    }

    /** Creates the vault. [decoyPin] may be null: the second slot is then random filler. */
    suspend fun setup(pin: CharArray, decoyPin: CharArray? = null) = mutex.withLock {
        check(load() == null) { "vault already configured" }
        require(decoyPin == null || !pin.contentEquals(decoyPin)) { "decoy PIN must differ" }
        val real = newSlot(pin)
        val second = decoyPin?.let(::newSlot) ?: fillerSlot()
        val slots = if (random.nextBoolean()) listOf(real, second) else listOf(second, real)
        save(Config(slots, 0, 0))
        _state.value = VaultState.Locked
    }

    suspend fun unlock(pin: CharArray): VaultUnlockResult = mutex.withLock {
        val config = load() ?: return@withLock VaultUnlockResult.Failed(0)
        val now = clock.nowMillis()
        if (now < config.lockedUntilMillis) return@withLock VaultUnlockResult.Failed(config.lockedUntilMillis - now)
        val pinBytes = encode(pin)
        var matchedIndex = -1
        var matchedKey: ByteArray? = null
        // Same work for every slot, regardless of outcome.
        config.slots.forEachIndexed { index, slot ->
            val stretched = kdf.derive(pinBytes, slot.salt)
            val verifier = HmacSha256.mac(stretched.copyOfRange(0, 32), VERIFIER_LABEL)
            val key = Hkdf.derive(stretched.copyOfRange(32, 64), slot.profileId, PROFILE_INFO, 32)
            val match = ConstantTime.equals(verifier, slot.verifier)
            if (match) {
                matchedIndex = index
                matchedKey = key
            } else {
                wipeAll(key)
            }
            wipeAll(stretched, verifier)
        }
        wipeAll(pinBytes)
        val key = matchedKey
        if (key == null) {
            val fails = config.failedAttempts + 1
            val lockout = backoffMillis(fails)
            save(Config(config.slots, fails, if (lockout > 0) now + lockout else 0))
            return@withLock VaultUnlockResult.Failed(lockout)
        }
        if (config.failedAttempts != 0) save(Config(config.slots, 0, 0))
        val profileId = ProfileId(config.slots[matchedIndex].profileId.toHex())
        _state.value = VaultState.Unlocked(profileId)
        VaultUnlockResult.Unlocked(ProfileSession(profileId, key, matchedIndex))
    }

    fun lock(session: ProfileSession? = null) {
        session?.close()
        if (_state.value is VaultState.Unlocked) _state.value = VaultState.Locked
    }

    /**
     * Re-keys the *other* slot with [newPin] from an unlocked session (adds/changes the decoy PIN).
     * Invoked from a decoy profile this overwrites the hidden slot, making the real vault unrecoverable —
     * a deliberate duress property: the operation behaves identically in both profiles.
     */
    suspend fun replaceOtherSlot(session: ProfileSession, newPin: CharArray) = mutex.withLock {
        val config = checkNotNull(load()) { "vault not configured" }
        val slots = config.slots.toMutableList()
        slots[1 - session.slotIndex] = newSlot(newPin)
        save(Config(slots, 0, 0))
    }

    private fun newSlot(pin: CharArray): Slot {
        val salt = CryptoRandom.bytes(SALT_BYTES, random)
        val pinBytes = encode(pin)
        val stretched = kdf.derive(pinBytes, salt)
        val verifier = HmacSha256.mac(stretched.copyOfRange(0, 32), VERIFIER_LABEL)
        wipeAll(stretched, pinBytes)
        return Slot(salt, CryptoRandom.bytes(PROFILE_ID_BYTES, random), verifier)
    }

    private fun fillerSlot() =
        Slot(CryptoRandom.bytes(SALT_BYTES, random), CryptoRandom.bytes(PROFILE_ID_BYTES, random), CryptoRandom.bytes(32, random))

    private fun encode(pin: CharArray): ByteArray {
        val buffer = Charsets.UTF_8.encode(java.nio.CharBuffer.wrap(pin))
        return ByteArray(buffer.remaining()).also { buffer.get(it) }.also { java.util.Arrays.fill(buffer.array(), 0) }
    }

    private suspend fun load(): Config? = store.read(BLOB)?.let { bytes ->
        val r = ByteReader(bytes)
        if (r.byte() != VERSION) throw MalformedDataException("vault version")
        val slots = List(SLOTS) { Slot(r.raw(SALT_BYTES), r.raw(PROFILE_ID_BYTES), r.raw(32)) }
        Config(slots, r.int(), r.long()).also { r.expectEnd() }
    }

    private suspend fun save(config: Config) {
        val w = ByteWriter().byte(VERSION)
        config.slots.forEach { w.raw(it.salt).raw(it.profileId).raw(it.verifier) }
        store.write(BLOB, w.int(config.failedAttempts).long(config.lockedUntilMillis).toByteArray())
    }

    /** Raw stored blob length (tests assert it is constant regardless of decoy configuration). */
    internal suspend fun storedSize(): Int = store.read(BLOB)?.size ?: 0

    companion object {
        const val SLOTS = 2
        private const val VERSION = 1
        private const val SALT_BYTES = 16
        private const val PROFILE_ID_BYTES = 16
        private const val BLOB = "vault.config.v1"
        private const val FREE_ATTEMPTS = 5
        private const val BASE_BACKOFF_MILLIS = 30_000L
        private const val MAX_BACKOFF_MILLIS = 3_600_000L
        private const val PROFILE_INFO = "Aether_Vault_ProfileKey"
        private val VERIFIER_LABEL = "Aether_Vault_Verifier".toByteArray()

        fun backoffMillis(failures: Int): Long = if (failures < FREE_ATTEMPTS) {
            0
        } else {
            minOf(MAX_BACKOFF_MILLIS, BASE_BACKOFF_MILLIS shl minOf(failures - FREE_ATTEMPTS, 10))
        }
    }
}
