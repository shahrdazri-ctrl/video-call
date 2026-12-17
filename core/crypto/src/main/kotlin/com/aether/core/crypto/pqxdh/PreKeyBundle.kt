package com.aether.core.crypto.pqxdh

import com.aether.core.crypto.InvalidSignatureException
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.identity.IdentityKey
import com.aether.core.crypto.identity.KeyEncoding
import com.aether.core.crypto.primitives.Ed25519
import com.aether.core.crypto.primitives.MlKem768
import com.aether.core.crypto.primitives.X25519
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter

/**
 * Public prekey bundle a recipient publishes to the server (fetched by the initiator while the
 * recipient may be offline). The one-time X25519 prekey is optional (server may have run out);
 * the PQ prekey is either a one-time or the last-resort ML-KEM-768 key, always signed.
 */
class PreKeyBundle(
    val registrationId: Int,
    val deviceId: Int,
    val identityKey: IdentityKey,
    val signedPreKeyId: Int,
    val signedPreKey: ByteArray,
    val signedPreKeySignature: ByteArray,
    val oneTimePreKeyId: Int?,
    val oneTimePreKey: ByteArray?,
    val kyberPreKeyId: Int,
    val kyberPreKey: ByteArray,
    val kyberPreKeySignature: ByteArray,
) {
    init {
        require(signedPreKey.size == X25519.KEY_BYTES) { "signed prekey must be 32 bytes" }
        require((oneTimePreKeyId == null) == (oneTimePreKey == null)) { "one-time prekey id/key mismatch" }
        require(oneTimePreKey == null || oneTimePreKey.size == X25519.KEY_BYTES) { "one-time prekey must be 32 bytes" }
        require(kyberPreKey.size == MlKem768.PUBLIC_KEY_BYTES) { "kyber prekey must be 1184 bytes" }
    }

    /** PQXDH step 1: the initiator verifies both prekey signatures against the bundle identity. */
    fun verifySignatures() {
        if (!identityKey.verify(KeyEncoding.x25519(signedPreKey), signedPreKeySignature)) {
            throw InvalidSignatureException("signed prekey signature invalid")
        }
        if (!identityKey.verify(KeyEncoding.mlKem768(kyberPreKey), kyberPreKeySignature)) {
            throw InvalidSignatureException("kyber prekey signature invalid")
        }
    }

    fun serialize(): ByteArray = ByteWriter()
        .byte(VERSION).int(registrationId).int(deviceId).raw(identityKey.serialize())
        .int(signedPreKeyId).raw(signedPreKey).bytes(signedPreKeySignature)
        .int(oneTimePreKeyId ?: 0).nullableBytes(oneTimePreKey)
        .int(kyberPreKeyId).raw(kyberPreKey).bytes(kyberPreKeySignature)
        .toByteArray()

    companion object {
        private const val VERSION = 1

        fun deserialize(bytes: ByteArray): PreKeyBundle = ByteReader(bytes).run {
            if (byte() != VERSION) throw MalformedDataException("bundle version")
            val regId = int()
            val deviceId = int()
            val identity = IdentityKey.deserialize(raw(IdentityKey.SERIALIZED_BYTES))
            val spkId = int()
            val spk = raw(X25519.KEY_BYTES)
            val spkSig = bytes(Ed25519.SIGNATURE_BYTES)
            val opkId = int()
            val opk = nullableBytes(X25519.KEY_BYTES)
            val kId = int()
            val k = raw(MlKem768.PUBLIC_KEY_BYTES)
            val kSig = bytes(Ed25519.SIGNATURE_BYTES)
            expectEnd()
            try {
                PreKeyBundle(regId, deviceId, identity, spkId, spk, spkSig, opk?.let { opkId }, opk, kId, k, kSig)
            } catch (e: IllegalArgumentException) {
                throw MalformedDataException("invalid bundle", e)
            }
        }
    }
}
