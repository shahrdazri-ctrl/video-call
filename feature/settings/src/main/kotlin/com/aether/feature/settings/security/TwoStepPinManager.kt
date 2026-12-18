package com.aether.feature.settings.security

import com.aether.core.common.ConstantTime
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.common.wipe
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.core.crypto.primitives.Argon2Params
import com.aether.core.crypto.primitives.Argon2id
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.Hkdf
import com.aether.core.crypto.twostep.RegistrationLockKey
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Server side of Two-Step Verification: the registration-lock token derived from the PIN. Re-registering the
 * account on a new phone then requires the PIN. Bound in `:app` to the account API.
 */
interface TwoStepVerificationGateway {
    /** Uploads [token] (32 bytes) as the registration lock, or removes the lock when `null`. */
    suspend fun setRegistrationLock(token: ByteArray?)

    /** E.164 number the account was registered with; `null` for passkey-only accounts (nothing to lock). */
    suspend fun accountPhoneNumber(): String?
}

/** Observable PIN status (never contains the PIN or any derived secret). */
data class TwoStepPinStatus(
    val enabled: Boolean = false,
    val lockedUntilMillis: Long = 0L,
    val lastVerifiedAtMillis: Long = 0L,
    val failedAttempts: Int = 0,
)

sealed interface PinVerification {
    data object Correct : PinVerification

    data class Wrong(val attemptsRemainingBeforeLockout: Int) : PinVerification

    data class LockedOut(val untilMillis: Long) : PinVerification

    data object NotEnabled : PinVerification
}

/** Result of [TwoStepPinManager.registrationLockFor]. */
sealed interface RegistrationLockProof {
    /** The PIN passed the local check; [token] is the server lock token (`null` for passkey-only accounts). */
    class Ready(val token: ByteArray?) : RegistrationLockProof

    /** The local verifier rejected the PIN (wrong, or locked out). */
    data class Rejected(val verification: PinVerification) : RegistrationLockProof
}

/**
 * Phase 169 — Two-Step Verification PIN.
 *
 * The local verifier is `HKDF(Argon2id(pin, random salt))`, kept in the hardware-sealed crypto blob store;
 * verification is constant-time and throttled (exponential lockout after [FREE_ATTEMPTS] failures). The server
 * registration-lock token comes from [RegistrationLockKey] (salted by the account's phone number), so a brand-new
 * phone can re-derive it from the PIN during re-registration (Phase 082) while the local verifier stays unrelated.
 */
class TwoStepPinManager(
    private val store: SecureBlobStore,
    private val gateway: TwoStepVerificationGateway,
    private val clock: Clock,
    private val dispatchers: AetherDispatchers,
    private val params: Argon2Params = Argon2Params.INTERACTIVE,
    private val random: SecureRandom = CryptoRandom.secure,
    private val lockParams: Argon2Params = RegistrationLockKey.PARAMS,
) {
    private val mutex = Mutex()
    private val _status = MutableStateFlow(TwoStepPinStatus())
    val status: StateFlow<TwoStepPinStatus> = _status.asStateFlow()

    /** Loads the persisted status; call once before showing the Security Center. */
    suspend fun refresh(): TwoStepPinStatus = mutex.withLock { publish(readRecord()) }

    suspend fun enable(pin: CharArray) = mutex.withLock {
        validate(pin)
        val salt = CryptoRandom.bytes(SALT_BYTES, random)
        val verifier = derive(pin, salt, params)
        val phone = gateway.accountPhoneNumber()
        val token = phone?.let { withContext(dispatchers.default) { RegistrationLockKey.derive(pin, it, lockParams) } }
        try {
            if (token != null) gateway.setRegistrationLock(token)
            val record = Record(salt, params, verifier, failedAttempts = 0, lockedUntil = 0, lastVerified = clock.nowMillis())
            writeRecord(record)
            publish(record)
        } finally {
            token?.wipe()
        }
    }

    /** Disables the PIN after confirming [currentPin]. */
    suspend fun disable(currentPin: CharArray): PinVerification = mutex.withLock {
        val result = verifyLocked(currentPin)
        if (result == PinVerification.Correct) {
            gateway.setRegistrationLock(null)
            store.delete(RECORD)
            publish(null)
        }
        result
    }

    /** Replaces the PIN after confirming [currentPin]. */
    suspend fun change(currentPin: CharArray, newPin: CharArray): PinVerification {
        validate(newPin)
        val result = mutex.withLock { verifyLocked(currentPin) }
        if (result == PinVerification.Correct) enable(newPin)
        return result
    }

    suspend fun verify(pin: CharArray): PinVerification = mutex.withLock { verifyLocked(pin) }

    /**
     * Account deletion: the registration-lock token for [pin]. With a local PIN record the PIN is first verified
     * (and throttled) here; without one (a reinstalled app on an account whose lock is still set) the server is the
     * only judge, and it throttles attempts itself. The caller wipes the token after use.
     */
    suspend fun registrationLockFor(pin: CharArray): RegistrationLockProof = mutex.withLock {
        if (readRecord() != null) {
            val verification = verifyLocked(pin)
            if (verification != PinVerification.Correct) return@withLock RegistrationLockProof.Rejected(verification)
        }
        val phone = gateway.accountPhoneNumber() ?: return@withLock RegistrationLockProof.Ready(null)
        RegistrationLockProof.Ready(withContext(dispatchers.default) { RegistrationLockKey.derive(pin, phone, lockParams) })
    }

    private suspend fun verifyLocked(pin: CharArray): PinVerification {
        val record = readRecord() ?: return PinVerification.NotEnabled
        val now = clock.nowMillis()
        if (record.lockedUntil > now) return PinVerification.LockedOut(record.lockedUntil)
        val verifier = derive(pin, record.salt, record.params)
        val correct = ConstantTime.equals(verifier, record.verifier)
        verifier.wipe()
        val updated = if (correct) {
            record.copy(failedAttempts = 0, lockedUntil = 0, lastVerified = now)
        } else {
            val failures = record.failedAttempts + 1
            record.copy(failedAttempts = failures, lockedUntil = lockoutUntil(failures, now))
        }
        writeRecord(updated)
        publish(updated)
        return when {
            correct -> PinVerification.Correct
            updated.lockedUntil > now -> PinVerification.LockedOut(updated.lockedUntil)
            else -> PinVerification.Wrong((FREE_ATTEMPTS - updated.failedAttempts).coerceAtLeast(0))
        }
    }

    private suspend fun derive(pin: CharArray, salt: ByteArray, params: Argon2Params): ByteArray = withContext(dispatchers.default) {
        val pinBytes = ByteArray(pin.size) { pin[it].code.toByte() }
        val stretched = Argon2id.derive(pinBytes, salt, params.copy(outputLength = KEY_BYTES))
        pinBytes.wipe()
        val verifier = Hkdf.derive(stretched, salt, VERIFIER_INFO, KEY_BYTES)
        stretched.wipe()
        verifier
    }

    private fun publish(record: Record?): TwoStepPinStatus {
        val status = if (record == null) {
            TwoStepPinStatus()
        } else {
            TwoStepPinStatus(true, record.lockedUntil, record.lastVerified, record.failedAttempts)
        }
        _status.value = status
        return status
    }

    private suspend fun readRecord(): Record? {
        val bytes = store.read(RECORD) ?: return null
        return try {
            Record.parse(bytes)
        } catch (e: MalformedDataException) {
            SafeLogger.w(TAG, e) { "unreadable two-step record" }
            null
        }
    }

    private suspend fun writeRecord(record: Record) = store.write(RECORD, record.serialize())

    private data class Record(
        val salt: ByteArray,
        val params: Argon2Params,
        val verifier: ByteArray,
        val failedAttempts: Int,
        val lockedUntil: Long,
        val lastVerified: Long,
    ) {
        fun serialize(): ByteArray = ByteWriter().byte(VERSION).raw(salt).int(params.iterations).int(params.memoryKiB)
            .int(params.parallelism).raw(verifier).int(failedAttempts).long(lockedUntil).long(lastVerified).toByteArray()

        override fun equals(other: Any?): Boolean = this === other

        override fun hashCode(): Int = System.identityHashCode(this)

        companion object {
            fun parse(bytes: ByteArray): Record = ByteReader(bytes).run {
                if (byte() != VERSION) throw MalformedDataException("unknown two-step record version")
                val salt = raw(SALT_BYTES)
                val params = try {
                    Argon2Params(int(), int(), int(), KEY_BYTES)
                } catch (e: IllegalArgumentException) {
                    throw MalformedDataException("invalid two-step parameters", e)
                }
                Record(salt, params, raw(KEY_BYTES), int(), long(), long()).also { expectEnd() }
            }
        }
    }

    companion object {
        const val PIN_LENGTH = 6
        const val FREE_ATTEMPTS = 5
        private const val VERSION = 1
        private const val SALT_BYTES = 16
        private const val KEY_BYTES = 32
        private const val RECORD = "settings.two_step_pin.v1"
        private const val VERIFIER_INFO = "Aether_TwoStep_Verifier_v1"
        private const val TAG = "TwoStepPin"
        private const val BASE_LOCKOUT_MILLIS = 30_000L
        private const val MAX_LOCKOUT_MILLIS = 24 * 60 * 60 * 1000L

        fun isValidPin(pin: CharArray): Boolean = pin.size == PIN_LENGTH && pin.all { it in '0'..'9' }

        private fun validate(pin: CharArray) = require(isValidPin(pin)) { "PIN must be $PIN_LENGTH digits" }

        /** No lockout for the first [FREE_ATTEMPTS] failures, then 30 s doubling per failure, capped at 24 h. */
        internal fun lockoutUntil(failures: Int, now: Long): Long {
            if (failures < FREE_ATTEMPTS) return 0L
            val exponent = (failures - FREE_ATTEMPTS).coerceAtMost(MAX_DOUBLINGS)
            return now + (BASE_LOCKOUT_MILLIS shl exponent).coerceAtMost(MAX_LOCKOUT_MILLIS)
        }

        private const val MAX_DOUBLINGS = 20
    }
}
