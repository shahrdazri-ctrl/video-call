package com.aether.core.webrtc.e2ee

/**
 * SFrame header (RFC 9605 §4.3): one config byte `|X|K K K|Y|C C C|` followed by the optional extended key id and
 * counter, both big-endian with the minimal number of bytes. Values 0–7 are stored inline in K / C.
 */
data class SFrameHeader(val keyId: Long, val counter: Long) {
    init {
        require(keyId >= 0 && counter >= 0) { "SFrame KID and CTR are unsigned" }
    }

    fun encode(): ByteArray {
        val kidBytes = if (keyId < INLINE_LIMIT) null else minimalBytes(keyId)
        val ctrBytes = if (counter < INLINE_LIMIT) null else minimalBytes(counter)
        val config = (if (kidBytes == null) keyId.toInt() shl 4 else X_FLAG or ((kidBytes.size - 1) shl 4)) or
            (if (ctrBytes == null) counter.toInt() else Y_FLAG or (ctrBytes.size - 1))
        val out = ByteArray(1 + (kidBytes?.size ?: 0) + (ctrBytes?.size ?: 0))
        out[0] = config.toByte()
        var offset = 1
        kidBytes?.copyInto(out, offset)?.also { offset += kidBytes.size }
        ctrBytes?.copyInto(out, offset)
        return out
    }

    companion object {
        private const val X_FLAG = 0x80
        private const val Y_FLAG = 0x08
        private const val INLINE_LIMIT = 8L
        private const val MAX_FIELD_BYTES = 8

        /** Parses a header from the start of [data]; returns the header and its encoded length. */
        fun decode(data: ByteArray): Pair<SFrameHeader, Int> {
            if (data.isEmpty()) throw SFrameException("empty SFrame")
            val config = data[0].toInt() and 0xFF
            var offset = 1
            val kid = if (config and X_FLAG == 0) {
                ((config shr 4) and 0x07).toLong()
            } else {
                val len = ((config shr 4) and 0x07) + 1
                readBig(data, offset, len).also { offset += len }
            }
            val ctr = if (config and Y_FLAG == 0) {
                (config and 0x07).toLong()
            } else {
                val len = (config and 0x07) + 1
                readBig(data, offset, len).also { offset += len }
            }
            return SFrameHeader(kid, ctr) to offset
        }

        private fun readBig(data: ByteArray, offset: Int, len: Int): Long {
            if (offset + len > data.size) throw SFrameException("truncated SFrame header")
            var value = 0L
            for (i in 0 until len) value = (value shl 8) or (data[offset + i].toLong() and 0xFF)
            if (len == MAX_FIELD_BYTES && value < 0) throw SFrameException("SFrame field exceeds 63 bits")
            return value
        }

        private fun minimalBytes(value: Long): ByteArray {
            var len = 1
            while (len < MAX_FIELD_BYTES && value ushr (len * 8) != 0L) len++
            return ByteArray(len) { i -> (value ushr ((len - 1 - i) * 8)).toByte() }
        }
    }
}

class SFrameException(message: String, cause: Throwable? = null) : Exception(message, cause)
