package com.aether.core.webrtc.e2ee

import com.aether.core.common.wipe
import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.primitives.AesGcm

/**
 * SFrame (RFC 9605) with cipher suite `AES_256_GCM_SHA512_128` (0x0005): per-KID key and salt from
 * `HKDF-SHA512(base_key)`, nonce = salt ⊕ CTR, AAD = header ‖ metadata, output = header ‖ ciphertext ‖ 16-byte tag.
 *
 * Used for E2EE in-call data messages (reactions, Watch-Together, PTT floor control) and as the reference model of
 * the native media frame cryptor; keys come from [CallMediaKeyRing].
 */
class SFrameCipher {
    private class KeyContext(val key: ByteArray, val salt: ByteArray) {
        fun wipe() {
            key.wipe()
            salt.wipe()
        }
    }

    private val keys = HashMap<Long, KeyContext>()
    private val counters = HashMap<Long, Long>()
    private val replay = HashMap<Long, ReplayWindow>()

    @Synchronized
    fun addKey(keyId: Long, baseKey: ByteArray) {
        val secret = HkdfSha512.extract(ByteArray(0), baseKey)
        val suffix = encodeU64(keyId) + byteArrayOf((SUITE shr 8).toByte(), SUITE.toByte())
        val key = HkdfSha512.expand(secret, KEY_LABEL + suffix, KEY_BYTES)
        val salt = HkdfSha512.expand(secret, SALT_LABEL + suffix, NONCE_BYTES)
        secret.wipe()
        keys.remove(keyId)?.wipe()
        keys[keyId] = KeyContext(key, salt)
        replay[keyId] = ReplayWindow()
    }

    @Synchronized
    fun removeKey(keyId: Long) {
        keys.remove(keyId)?.wipe()
        replay.remove(keyId)
        counters.remove(keyId)
    }

    @Synchronized
    fun hasKey(keyId: Long): Boolean = keyId in keys

    @Synchronized
    fun encrypt(keyId: Long, plaintext: ByteArray, metadata: ByteArray = EMPTY): ByteArray {
        val ctx = keys[keyId] ?: throw SFrameException("no SFrame key $keyId")
        val counter = counters[keyId] ?: 0L
        if (counter == Long.MAX_VALUE) throw SFrameException("SFrame counter exhausted; rotate the key")
        counters[keyId] = counter + 1
        val header = SFrameHeader(keyId, counter).encode()
        val sealed = AesGcm.encrypt(ctx.key, nonce(ctx.salt, counter), plaintext, header + metadata)
        return header + sealed
    }

    @Synchronized
    fun decrypt(frame: ByteArray, metadata: ByteArray = EMPTY): ByteArray {
        val (header, headerLength) = SFrameHeader.decode(frame)
        val ctx = keys[header.keyId] ?: throw SFrameException("unknown SFrame key ${header.keyId}")
        if (frame.size - headerLength < TAG_BYTES) throw SFrameException("SFrame too short")
        val window = replay.getValue(header.keyId)
        if (!window.check(header.counter)) throw SFrameException("replayed SFrame counter ${header.counter}")
        val aad = frame.copyOfRange(0, headerLength) + metadata
        val plaintext = try {
            AesGcm.decrypt(ctx.key, nonce(ctx.salt, header.counter), frame.copyOfRange(headerLength, frame.size), aad)
        } catch (e: InvalidMessageException) {
            throw SFrameException("SFrame authentication failed", e)
        }
        window.accept(header.counter)
        return plaintext
    }

    @Synchronized
    fun clear() {
        keys.values.forEach(KeyContext::wipe)
        keys.clear()
        counters.clear()
        replay.clear()
    }

    private fun nonce(salt: ByteArray, counter: Long): ByteArray {
        val nonce = salt.copyOf()
        for (i in 0 until Long.SIZE_BYTES) {
            val index = NONCE_BYTES - 1 - i
            nonce[index] = (nonce[index].toInt() xor ((counter ushr (i * 8)).toInt() and 0xFF)).toByte()
        }
        return nonce
    }

    /** 64-entry sliding anti-replay window per key id. */
    private class ReplayWindow {
        private var highest = -1L
        private var bitmap = 0L

        fun check(counter: Long): Boolean = when {
            counter > highest -> true
            highest - counter >= WINDOW -> false
            else -> bitmap and (1L shl (highest - counter).toInt()) == 0L
        }

        fun accept(counter: Long) {
            if (counter > highest) {
                val shift = counter - highest
                bitmap = if (shift >= WINDOW) 1L else (bitmap shl shift.toInt()) or 1L
                highest = counter
            } else {
                bitmap = bitmap or (1L shl (highest - counter).toInt())
            }
        }

        private companion object {
            const val WINDOW = 64L
        }
    }

    companion object {
        const val SUITE = 0x0005
        const val KEY_BYTES = 32
        const val NONCE_BYTES = 12
        const val TAG_BYTES = 16
        private val EMPTY = ByteArray(0)
        private val KEY_LABEL = "SFrame 1.0 Secret key ".toByteArray(Charsets.US_ASCII)
        private val SALT_LABEL = "SFrame 1.0 Secret salt ".toByteArray(Charsets.US_ASCII)

        private fun encodeU64(value: Long) = ByteArray(Long.SIZE_BYTES) { i -> (value ushr ((7 - i) * 8)).toByte() }
    }
}
