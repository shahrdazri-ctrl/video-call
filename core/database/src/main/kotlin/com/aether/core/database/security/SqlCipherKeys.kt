package com.aether.core.database.security

/**
 * Formats a 256-bit key as an SQLCipher raw-key literal (`x'<64 hex chars>'`).
 *
 * Passing the raw key (instead of a passphrase) makes SQLCipher skip its PBKDF2-HMAC-SHA512 derivation
 * (256,000 iterations), which would otherwise run again for every pooled WAL connection. The key is
 * already uniformly random (Keystore-generated), so the KDF adds no security.
 *
 * The literal is built directly into a byte array — never a [String] — so it can be wiped and never lingers
 * in the immutable string pool.
 */
internal object SqlCipherKeys {
    private val HEX = "0123456789abcdef".toByteArray(Charsets.US_ASCII)

    fun rawKeyLiteral(key: ByteArray): ByteArray {
        require(key.size == DatabaseKeyProvider.KEY_SIZE_BYTES) {
            "SQLCipher key must be ${DatabaseKeyProvider.KEY_SIZE_BYTES} bytes"
        }
        val out = ByteArray(key.size * 2 + 3)
        out[0] = 'x'.code.toByte()
        out[1] = '\''.code.toByte()
        key.forEachIndexed { i, b ->
            out[2 + i * 2] = HEX[(b.toInt() shr 4) and 0xF]
            out[3 + i * 2] = HEX[b.toInt() and 0xF]
        }
        out[out.size - 1] = '\''.code.toByte()
        return out
    }
}
