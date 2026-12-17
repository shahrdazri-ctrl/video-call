package com.aether.core.crypto.twostep

import com.aether.core.common.wipe
import com.aether.core.crypto.primitives.Argon2Params
import com.aether.core.crypto.primitives.Argon2id
import com.aether.core.crypto.primitives.Hkdf
import com.aether.core.crypto.primitives.Sha

/**
 * Two-Step Verification registration-lock token (Phase 082/169).
 *
 * The token must be re-derivable on a **new** phone from nothing but the PIN and the number being registered, so its
 * Argon2id salt is a domain-separated hash of the E.164 number rather than a random value stored on the old device.
 * The server stores only `SHA-256(token)` and checks it in constant time after a successful OTP (which it consumes,
 * so each PIN guess costs a fresh SMS and the OTP rate limits apply). The local PIN verifier of the settings screen
 * is derived separately, so nothing the server holds can verify a PIN guess offline without the Argon2id work.
 *
 * The parameters are fixed: changing them would lock every existing account out of re-registration.
 */
object RegistrationLockKey {
    const val TOKEN_BYTES = 32
    private const val SALT_BYTES = 16
    private const val SALT_DOMAIN = "Aether_RegistrationLock_Salt_v1"
    private const val TOKEN_INFO = "Aether_TwoStep_RegistrationLock_v2"

    /** Argon2id cost of the token; identical on every device by construction. */
    val PARAMS: Argon2Params = Argon2Params.INTERACTIVE

    /** Derives the 32-byte token for [pin] on the account registered with [phoneE164] (e.g. `+14155550123`). */
    fun derive(pin: CharArray, phoneE164: String, params: Argon2Params = PARAMS): ByteArray {
        require(phoneE164.startsWith("+") && phoneE164.length > 1) { "phone number must be E.164" }
        require(pin.isNotEmpty()) { "empty PIN" }
        val salt = salt(phoneE164)
        val pinBytes = ByteArray(pin.size) { pin[it].code.toByte() }
        val stretched = Argon2id.derive(pinBytes, salt, params.copy(outputLength = TOKEN_BYTES))
        pinBytes.wipe()
        return try {
            Hkdf.derive(stretched, salt, TOKEN_INFO, TOKEN_BYTES)
        } finally {
            stretched.wipe()
        }
    }

    /** Public, deterministic per-number salt (not secret: it only prevents cross-account precomputation). */
    fun salt(phoneE164: String): ByteArray =
        Sha.sha256(SALT_DOMAIN.encodeToByteArray(), byteArrayOf(0), phoneE164.encodeToByteArray()).copyOf(SALT_BYTES)
}
