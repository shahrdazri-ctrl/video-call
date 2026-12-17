package com.aether.core.crypto.backup

import com.aether.core.common.ConstantTime
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.primitives.CryptoRandom
import java.security.SecureRandom

/**
 * 64-character recovery key (320 bits) over a 32-symbol alphabet without ambiguous letters
 * (Crockford base32, lower case). Displayed in 16 groups of 4; parsing is tolerant of spaces, dashes,
 * case and the look-alikes o→0, i/l→1.
 */
class RecoveryKey private constructor(private val chars: CharArray) {
    /** Canonical 64-char form used as Argon2id input. */
    fun canonicalBytes(): ByteArray = ByteArray(LENGTH) { chars[it].code.toByte() }

    /** `abcd efgh …` — 16 groups of 4 for display/printing. */
    fun formatted(): String = String(chars).chunked(GROUP).joinToString(" ")

    fun destroy() = chars.fill('0')

    override fun toString() = "RecoveryKey([REDACTED])"

    override fun equals(other: Any?) = other is RecoveryKey && ConstantTime.equals(canonicalBytes(), other.canonicalBytes())

    override fun hashCode() = canonicalBytes().contentHashCode()

    companion object {
        const val LENGTH = 64
        private const val GROUP = 4
        const val ALPHABET = "0123456789abcdefghjkmnpqrstvwxyz"

        fun generate(random: SecureRandom = CryptoRandom.secure): RecoveryKey =
            RecoveryKey(CharArray(LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })

        fun parse(input: String): RecoveryKey {
            val normalized = input.lowercase()
                .filterNot { it.isWhitespace() || it == '-' }
                .map {
                    when (it) {
                        'o' -> '0'
                        'i', 'l' -> '1'
                        else -> it
                    }
                }
            if (normalized.size != LENGTH) throw MalformedDataException("recovery key must have $LENGTH characters")
            if (normalized.any { it !in ALPHABET }) throw MalformedDataException("recovery key contains invalid characters")
            return RecoveryKey(normalized.toCharArray())
        }
    }
}
