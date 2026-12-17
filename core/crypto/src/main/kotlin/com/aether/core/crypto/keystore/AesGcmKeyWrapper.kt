package com.aether.core.crypto.keystore

import com.aether.core.common.wipe
import com.aether.core.crypto.KeyStoreFailureException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Software [KeyWrapper] over a caller-supplied 256-bit key (AES-256-GCM, random 96-bit IV).
 * Used for keys that are themselves derived from user secrets (vault PIN keys, backup keys) and as the
 * JVM-testable stand-in for the hardware wrapper. Call [destroy] to zeroize the key copy.
 */
class AesGcmKeyWrapper(key: ByteArray, private val random: SecureRandom = SecureRandom()) : KeyWrapper {
    private val keyBytes: ByteArray = key.copyOf()

    init {
        require(key.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
    }

    override fun wrap(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
        val iv = ByteArray(KeyWrapper.IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(KeyWrapper.TAG_BITS, iv))
        cipher.updateAAD(associatedData)
        val ct = cipher.doFinal(plaintext)
        return byteArrayOf(KeyWrapper.BLOB_VERSION.toByte()) + iv + ct
    }

    override fun unwrap(wrapped: ByteArray, associatedData: ByteArray): ByteArray {
        if (wrapped.size < 1 + KeyWrapper.IV_BYTES + KeyWrapper.TAG_BITS / 8 || wrapped[0].toInt() != KeyWrapper.BLOB_VERSION) {
            throw KeyStoreFailureException(KeyStoreFailureException.Reason.CORRUPTED)
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val iv = wrapped.copyOfRange(1, 1 + KeyWrapper.IV_BYTES)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(KeyWrapper.TAG_BITS, iv))
            cipher.updateAAD(associatedData)
            cipher.doFinal(wrapped, 1 + KeyWrapper.IV_BYTES, wrapped.size - 1 - KeyWrapper.IV_BYTES)
        } catch (e: GeneralSecurityException) {
            throw KeyStoreFailureException(KeyStoreFailureException.Reason.CORRUPTED, e)
        }
    }

    fun destroy() = keyBytes.wipe()

    private companion object {
        const val KEY_BYTES = 32
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
