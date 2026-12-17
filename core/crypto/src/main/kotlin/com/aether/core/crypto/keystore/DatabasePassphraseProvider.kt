package com.aether.core.crypto.keystore

import java.security.SecureRandom
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Supplies the 256-bit SQLCipher passphrase. Every call returns a fresh copy that the caller must
 * zeroize (`wipe()`) once the database is opened.
 */
interface DatabasePassphraseProvider {
    suspend fun passphrase(): ByteArray
}

/**
 * Phase 041 — generates a 256-bit random passphrase on first use and keeps it only in wrapped form
 * (the backing [SecureBlobStore] is sealed by the hardware master key in production).
 */
class WrappedDatabasePassphraseProvider(
    private val store: SecureBlobStore,
    private val random: SecureRandom = SecureRandom(),
) : DatabasePassphraseProvider {
    private val mutex = Mutex()

    override suspend fun passphrase(): ByteArray = mutex.withLock {
        store.read(BLOB_NAME)?.let { existing ->
            check(existing.size == PASSPHRASE_BYTES) { "stored passphrase has unexpected length" }
            return@withLock existing
        }
        val fresh = ByteArray(PASSPHRASE_BYTES).also(random::nextBytes)
        store.write(BLOB_NAME, fresh)
        fresh
    }

    companion object {
        const val PASSPHRASE_BYTES = 32
        const val BLOB_NAME = "db_passphrase.v1"
    }
}
