package com.aether.core.sync.history

import com.aether.core.common.wipe
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.device.AccountDeviceKeys
import com.aether.core.crypto.identity.IdentityKeyPair
import com.aether.core.crypto.primitives.AesGcm
import com.aether.core.crypto.primitives.Hkdf
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/**
 * Seals history chunks for one transfer: JSON → Deflate → AES-256-GCM under a key derived from the account identity
 * (only the account's devices can derive it) and the transfer id; the associated data binds every chunk to its
 * transfer and index, so chunks cannot be replayed, reordered or moved between transfers.
 */
internal class HistoryCodec(
    identity: IdentityKeyPair,
    private val transferId: ByteArray,
    private val random: SecureRandom,
) : AutoCloseable {
    private val key: ByteArray = AccountDeviceKeys.derive(identity, AccountDeviceKeys.Purpose.HistoryTransfer).let { base ->
        try {
            Hkdf.derive(base, transferId, INFO, KEY_BYTES)
        } finally {
            base.wipe()
        }
    }

    fun <T> seal(index: Int, value: T, serializer: KSerializer<T>): ByteArray =
        AesGcm.seal(key, deflate(json.encodeToString(serializer, value).toByteArray()), ad(index), random)

    /** @throws com.aether.core.crypto.CryptoException when the chunk is not ours, was altered or moved. */
    fun <T> open(index: Int, sealed: ByteArray, serializer: KSerializer<T>): T {
        val plain = inflate(AesGcm.open(key, sealed, ad(index)))
        return json.decodeFromString(serializer, plain.decodeToString())
    }

    override fun close() = key.wipe()

    private fun ad(index: Int) = ByteBuffer.allocate(AD_PREFIX.size + transferId.size + Int.SIZE_BYTES)
        .put(AD_PREFIX).put(transferId).putInt(index).array()

    private fun deflate(bytes: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        return try {
            deflater.setInput(bytes)
            deflater.finish()
            val out = ByteArrayOutputStream(bytes.size / 2 + BUFFER)
            val buffer = ByteArray(BUFFER)
            while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflate(bytes: ByteArray): ByteArray {
        val inflater = Inflater()
        return try {
            inflater.setInput(bytes)
            val out = ByteArrayOutputStream(bytes.size * 3)
            val buffer = ByteArray(BUFFER)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) throw MalformedDataException("truncated history chunk")
                out.write(buffer, 0, n)
                if (out.size() > MAX_PLAIN) throw MalformedDataException("history chunk too large")
            }
            out.toByteArray()
        } catch (e: DataFormatException) {
            throw MalformedDataException("corrupt history chunk", e)
        } finally {
            inflater.end()
        }
    }

    companion object {
        const val MANIFEST = -1
        private const val INFO = "Aether_HistoryChunk_v1"
        private const val KEY_BYTES = 32
        private const val BUFFER = 8 * 1024
        private const val MAX_PLAIN = 16 * 1024 * 1024
        private val AD_PREFIX = "Aether_History_v1".toByteArray()
        private val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }
    }
}
