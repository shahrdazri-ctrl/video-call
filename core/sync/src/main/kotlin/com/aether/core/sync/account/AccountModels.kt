package com.aether.core.sync.account

import com.aether.core.common.id.Ulid
import java.io.IOException

/** Registration state of this installation, the input of the app's start-up routing and of `AppRuntime`. */
sealed interface AccountState {
    /** The encrypted account record has not been read yet (first few milliseconds after process start). */
    data object Loading : AccountState

    /** No account on this device: onboarding (phone OTP or passkey) must run. */
    data object Unregistered : AccountState

    /**
     * This device is registered as [deviceId] of account [userId]. [isPrimary] devices own the account identity and
     * may link companions. [preKeysPublished] is false while the initial prekey upload is still pending (retried by
     * the runtime); peers cannot start sessions with this device until it is true.
     */
    data class Registered(
        val userId: Ulid,
        val deviceId: Int,
        val isPrimary: Boolean,
        val displayName: String?,
        val preKeysPublished: Boolean,
    ) : AccountState

    /** The hardware-sealed account record exists but cannot be read (Keystore failure); never treated as signed out. */
    data class Unavailable(val reason: String) : AccountState
}

/**
 * An OTP verification in progress (`POST /v1/auth/phone/start`) for [phoneE164]. The code was sent by SMS (or is the
 * dev OTP). The gateway consumes the session on every verify attempt that passes the code check, so a registration
 * lock rejection (423) needs a fresh verification.
 */
class PhoneVerification(val sessionId: String, val expiresInSeconds: Int, val phoneE164: String) {
    override fun toString(): String = "PhoneVerification(expiresIn=$expiresInSeconds, phone=[REDACTED])"
}

/**
 * WebAuthn creation options for a passkey-backed account (`POST /v1/auth/passkey/register/start`); the auth UI turns
 * them into a `CreatePublicKeyCredentialRequest` with [userHandle] as `user.id`.
 */
class PasskeyCreationOptions(val challenge: ByteArray, val rpId: String, val userId: String, val userHandle: ByteArray)

/** WebAuthn assertion options for recovering an account onto this device (`POST /v1/auth/passkey/login/start`). */
class PasskeyAssertionOptions(val challenge: ByteArray, val rpId: String)

/** The authenticator's registration response (raw bytes of the base64url fields of `AuthenticatorAttestationResponse`). */
class PasskeyAttestation(val credentialId: ByteArray, val clientDataJson: ByteArray, val attestationObject: ByteArray)

/** The authenticator's assertion response (`AuthenticatorAssertionResponse`). */
class PasskeyAssertion(
    val credentialId: ByteArray,
    val clientDataJson: ByteArray,
    val authenticatorData: ByteArray,
    val signature: ByteArray,
)

/** A device of this account as listed by the server (`GET /v1/devices`). */
class LinkedDevice(
    val deviceId: Int,
    val registrationId: Int,
    val createdAtIso: String,
    val lastSeenAtIso: String,
    val isThisDevice: Boolean,
    /** The device's label sealed under the account's device-label key (`DeviceLabel`); the gateway cannot read it. */
    val encryptedName: ByteArray? = null,
) {
    override fun toString() = "LinkedDevice(id=$deviceId, lastSeen=$lastSeenAtIso)"
}

/** The requested account operation needs a registered device. */
/** A passkey added to the account (`GET /v1/account/passkeys`); times are RFC 3339 strings from the gateway. */
class AccountPasskey(val credentialId: ByteArray, val createdAtIso: String, val lastUsedAtIso: String?) {
    override fun toString(): String = "AccountPasskey(createdAt=$createdAtIso)"
}

class NotRegisteredException : IOException("this device is not registered")

/**
 * Outcome of [AccountManager.deleteAccount]. Network failures are thrown as `IOException` instead, so callers can tell
 * "try again" from a definitive answer.
 */
sealed interface AccountDeletionOutcome {
    /** The account is gone at the server and every local trace has been wiped. */
    data object Deleted : AccountDeletionOutcome

    /** The account has a registration lock: the Two-Step Verification PIN is needed (or the one given was wrong). */
    data object RegistrationLockRequired : AccountDeletionOutcome

    /** A PIN attempt was made too recently; wait before retrying. */
    data object RateLimited : AccountDeletionOutcome

    /** Only the primary device may delete the account; this is a linked companion. */
    data object NotPrimary : AccountDeletionOutcome
}

/** What the primary device signs to delete its account (`AccountDeletionMessage` in `backend/internal/auth/deletion.go`). */
object AccountDeletionProof {
    private val DOMAIN = "AETHER-DELETE-V1".toByteArray(Charsets.US_ASCII)

    /** `"AETHER-DELETE-V1" || nonce || user id (16 bytes) || device id (1 byte)`. */
    fun message(nonce: ByteArray, userId: Ulid, deviceId: Int): ByteArray =
        DOMAIN + nonce + userId.toBytes() + byteArrayOf(deviceId.toByte())
}
