package com.aether.core.database.security

/**
 * Source of the SQLCipher key for the local encrypted database (law 5: all local messages, keys and FTS
 * indexes live in SQLCipher 4 / AES-256).
 *
 * The production implementation lives in `:core:crypto` (Phase 041): a 256-bit random key generated once
 * and stored wrapped by an Android Keystore / StrongBox AES-256-GCM key. `:app` binds it with Hilt
 * (`@Binds DatabaseKeyProvider`); this module only consumes the contract.
 *
 * Contract:
 * - [loadKey] returns a **fresh copy** of exactly [KEY_SIZE_BYTES] raw key bytes. The database layer
 *   wipes its copy after deriving the SQLCipher raw-key literal, so implementations must never hand out
 *   their cached array.
 * - The same key must be returned for the lifetime of the database file (rotation is done with
 *   `PRAGMA rekey` by the crypto layer, never by returning a different key).
 * - It is a blocking call (Keystore unwrap). It is invoked lazily, exactly once per process, on the
 *   thread performing the first database access — Room guarantees that is never the main thread.
 * - Throws [DatabaseKeyUnavailableException] when the key cannot be produced (e.g. Keystore invalidated
 *   after a biometric change); the database then refuses to open instead of creating an unencrypted file.
 */
fun interface DatabaseKeyProvider {
    fun loadKey(): ByteArray

    companion object {
        const val KEY_SIZE_BYTES = 32
    }
}

class DatabaseKeyUnavailableException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
