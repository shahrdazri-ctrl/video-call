package com.aether.core.crypto.keystore

/**
 * Wraps (encrypts + authenticates) small secrets such as the SQLCipher passphrase or identity private
 * keys under a master key. [associatedData] binds the blob to its purpose/location: a blob unwrapped
 * with different associated data fails authentication, so blobs cannot be swapped between slots.
 */
interface KeyWrapper {
    fun wrap(plaintext: ByteArray, associatedData: ByteArray = EMPTY): ByteArray

    /** @throws com.aether.core.crypto.KeyStoreFailureException when the blob was tampered with or the key is unusable. */
    fun unwrap(wrapped: ByteArray, associatedData: ByteArray = EMPTY): ByteArray

    companion object {
        val EMPTY = ByteArray(0)

        /** Blob layout version byte; the blob is `version || iv(12) || ciphertext || tag(16)`. */
        const val BLOB_VERSION: Int = 1
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
