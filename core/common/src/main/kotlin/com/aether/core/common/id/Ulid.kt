package com.aether.core.common.id

/**
 * 128-bit Universally Unique Lexicographically Sortable Identifier.
 * Layout: 48-bit big-endian millisecond timestamp | 80-bit randomness.
 * Canonical form is 26 chars of Crockford Base32, which sorts identically to the binary form.
 */
@JvmInline
value class Ulid private constructor(val value: String) : Comparable<Ulid> {

    val timestampMillis: Long get() = decodeTimestamp(value)

    override fun compareTo(other: Ulid): Int = value.compareTo(other.value)

    override fun toString(): String = value

    fun toBytes(): ByteArray {
        val out = ByteArray(BYTES)
        var bitBuffer = 0L
        var bits = 0
        var idx = 0
        // 26 chars * 5 bits = 130 bits; the first char only contributes its low 3 bits.
        for ((i, c) in value.withIndex()) {
            val v = decodeChar(c).toLong()
            if (i == 0) {
                bitBuffer = v and 0x7
                bits = 3
            } else {
                bitBuffer = (bitBuffer shl 5) or v
                bits += 5
            }
            while (bits >= 8) {
                bits -= 8
                out[idx++] = ((bitBuffer shr bits) and 0xFF).toByte()
            }
        }
        return out
    }

    companion object {
        const val LENGTH = 26
        const val BYTES = 16
        const val MAX_TIMESTAMP = (1L shl 48) - 1
        private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

        fun parse(text: String): Ulid {
            require(text.length == LENGTH) { "ULID must be $LENGTH chars" }
            val upper = text.uppercase()
            upper.forEach { decodeChar(it) }
            require(upper[0] <= '7') { "ULID overflow" }
            return Ulid(upper)
        }

        fun parseOrNull(text: String): Ulid? = runCatching { parse(text) }.getOrNull()

        fun fromBytes(bytes: ByteArray): Ulid {
            require(bytes.size == BYTES) { "ULID needs $BYTES bytes" }
            val sb = StringBuilder(LENGTH)
            // Emit 130 bits: prepend two zero bits then read in 5-bit groups.
            var buffer = 0L
            var bits = 2
            for (b in bytes) {
                buffer = (buffer shl 8) or (b.toLong() and 0xFF)
                bits += 8
                while (bits >= 5) {
                    bits -= 5
                    sb.append(ALPHABET[((buffer shr bits) and 0x1F).toInt()])
                }
                buffer = buffer and ((1L shl bits) - 1)
            }
            check(sb.length == LENGTH)
            return Ulid(sb.toString())
        }

        internal fun encode(timestamp: Long, randomHi: Long, randomLo: Long): Ulid {
            require(timestamp in 0..MAX_TIMESTAMP) { "timestamp out of range" }
            val bytes = ByteArray(BYTES)
            for (i in 0 until 6) bytes[i] = (timestamp shr (40 - 8 * i)).toByte()
            // randomHi carries 16 bits, randomLo carries 64 bits.
            bytes[6] = (randomHi shr 8).toByte()
            bytes[7] = randomHi.toByte()
            for (i in 0 until 8) bytes[8 + i] = (randomLo shr (56 - 8 * i)).toByte()
            return fromBytes(bytes)
        }

        private fun decodeChar(c: Char): Int {
            val i = ALPHABET.indexOf(c.uppercaseChar())
            require(i >= 0) { "invalid ULID character" }
            return i
        }

        private fun decodeTimestamp(v: String): Long {
            var ts = 0L
            for (i in 0 until 10) ts = (ts shl 5) or decodeChar(v[i]).toLong()
            return ts
        }
    }
}
