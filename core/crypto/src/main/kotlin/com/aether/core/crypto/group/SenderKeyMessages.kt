package com.aether.core.crypto.group

import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.primitives.Ed25519
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import java.nio.ByteBuffer
import java.util.UUID

internal fun UUID.toBytes(): ByteArray = ByteBuffer.allocate(16).putLong(mostSignificantBits).putLong(leastSignificantBits).array()

internal fun uuidFrom(bytes: ByteArray): UUID = ByteBuffer.wrap(bytes).let { UUID(it.long, it.long) }

/**
 * Hands a sender's current chain to one group member; always sent inside a pairwise (1:1 Double
 * Ratchet) session, never in the clear.
 */
class SenderKeyDistributionMessage(
    val distributionId: UUID,
    val keyId: Int,
    val iteration: Int,
    val chainKey: ByteArray,
    val signingPublic: ByteArray,
) {
    fun serialize(): ByteArray = ByteWriter().byte(VERSION).raw(distributionId.toBytes()).int(keyId).int(iteration)
        .raw(chainKey).raw(signingPublic).toByteArray()

    override fun toString() = "SenderKeyDistributionMessage(keyId=$keyId, iteration=$iteration)"

    companion object {
        const val VERSION = 0x41

        fun deserialize(bytes: ByteArray): SenderKeyDistributionMessage = try {
            ByteReader(bytes).run {
                if (byte() != VERSION) throw MalformedDataException("skdm version")
                SenderKeyDistributionMessage(uuidFrom(raw(16)), int(), int(), raw(32), raw(Ed25519.PUBLIC_KEY_BYTES)).also {
                    expectEnd()
                    if (it.iteration < 0) throw MalformedDataException("negative iteration")
                }
            }
        } catch (e: MalformedDataException) {
            throw InvalidMessageException("malformed sender key distribution message", e)
        }
    }
}

/** Group ciphertext: `header || ciphertext` signed with the sender's chain signing key (Ed25519). */
class SenderKeyMessage(
    val distributionId: UUID,
    val keyId: Int,
    val iteration: Int,
    val ciphertext: ByteArray,
    val signature: ByteArray,
) {
    internal val header: ByteArray get() = header(distributionId, keyId, iteration)

    internal fun signedPart(): ByteArray = ByteWriter().raw(header).bytes(ciphertext).toByteArray()

    fun serialize(): ByteArray = signedPart() + signature

    companion object {
        const val VERSION = 0x42

        internal fun header(distributionId: UUID, keyId: Int, iteration: Int): ByteArray =
            ByteWriter().byte(VERSION).raw(distributionId.toBytes()).int(keyId).int(iteration).toByteArray()

        fun deserialize(bytes: ByteArray): SenderKeyMessage = try {
            if (bytes.size < Ed25519.SIGNATURE_BYTES + 1) throw MalformedDataException("too short")
            val body = bytes.copyOfRange(0, bytes.size - Ed25519.SIGNATURE_BYTES)
            ByteReader(body).run {
                if (byte() != VERSION) throw MalformedDataException("sender key message version")
                SenderKeyMessage(uuidFrom(raw(16)), int(), int(), bytes(), bytes.copyOfRange(body.size, bytes.size)).also {
                    expectEnd()
                    if (it.iteration < 0) throw MalformedDataException("negative iteration")
                }
            }
        } catch (e: MalformedDataException) {
            throw InvalidMessageException("malformed sender key message", e)
        }
    }
}
