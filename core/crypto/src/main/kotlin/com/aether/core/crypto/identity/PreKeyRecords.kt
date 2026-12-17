package com.aether.core.crypto.identity

import com.aether.core.crypto.InvalidSignatureException
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.primitives.Ed25519
import com.aether.core.crypto.primitives.MlKem768
import com.aether.core.crypto.primitives.MlKemKeyPair
import com.aether.core.crypto.primitives.X25519
import com.aether.core.crypto.primitives.X25519KeyPair
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter

/** Signed X25519 prekey (rotated every 7 days, Phase 047). */
class SignedPreKeyRecord(val id: Int, val keyPair: X25519KeyPair, val signature: ByteArray, val timestampMillis: Long) {
    fun verify(identity: IdentityKey) {
        if (!identity.verify(KeyEncoding.x25519(keyPair.publicKey), signature)) throw InvalidSignatureException("signed prekey signature")
    }

    fun serialize(): ByteArray = ByteWriter().byte(VERSION).int(id).raw(keyPair.privateKey).raw(keyPair.publicKey)
        .bytes(signature).long(timestampMillis).toByteArray()

    override fun toString(): String = "SignedPreKeyRecord(id=$id, ts=$timestampMillis)"

    companion object {
        private const val VERSION = 1

        fun deserialize(bytes: ByteArray): SignedPreKeyRecord = ByteReader(bytes).run {
            if (byte() != VERSION) throw MalformedDataException("signed prekey version")
            SignedPreKeyRecord(int(), X25519KeyPair(raw(X25519.KEY_BYTES), raw(X25519.KEY_BYTES)), bytes(Ed25519.SIGNATURE_BYTES), long())
                .also { expectEnd() }
        }
    }
}

/** Unsigned one-time X25519 prekey (consumed by exactly one PQXDH handshake). */
class OneTimePreKeyRecord(val id: Int, val keyPair: X25519KeyPair) {
    fun serialize(): ByteArray = ByteWriter().byte(VERSION).int(id).raw(keyPair.privateKey).raw(keyPair.publicKey).toByteArray()

    override fun toString(): String = "OneTimePreKeyRecord(id=$id)"

    companion object {
        private const val VERSION = 1

        fun deserialize(bytes: ByteArray): OneTimePreKeyRecord = ByteReader(bytes).run {
            if (byte() != VERSION) throw MalformedDataException("one-time prekey version")
            OneTimePreKeyRecord(int(), X25519KeyPair(raw(X25519.KEY_BYTES), raw(X25519.KEY_BYTES))).also { expectEnd() }
        }
    }
}

/**
 * Signed ML-KEM-768 post-quantum prekey. One-time PQ prekeys are deleted after use; the
 * [lastResort] key is reused when the server has run out of one-time PQ prekeys.
 */
class KyberPreKeyRecord(
    val id: Int,
    val keyPair: MlKemKeyPair,
    val signature: ByteArray,
    val timestampMillis: Long,
    val lastResort: Boolean,
) {
    fun verify(identity: IdentityKey) {
        if (!identity.verify(KeyEncoding.mlKem768(keyPair.publicKey), signature)) throw InvalidSignatureException("kyber prekey signature")
    }

    fun serialize(): ByteArray = ByteWriter().byte(VERSION).int(id).bytes(keyPair.privateKey).raw(keyPair.publicKey)
        .bytes(signature).long(timestampMillis).bool(lastResort).toByteArray()

    override fun toString(): String = "KyberPreKeyRecord(id=$id, lastResort=$lastResort)"

    companion object {
        private const val VERSION = 1

        fun deserialize(bytes: ByteArray): KyberPreKeyRecord = ByteReader(bytes).run {
            if (byte() != VERSION) throw MalformedDataException("kyber prekey version")
            KyberPreKeyRecord(
                id = int(),
                keyPair = MlKemKeyPair(bytes(MAX_KEM_PRIVATE), raw(MlKem768.PUBLIC_KEY_BYTES)),
                signature = bytes(Ed25519.SIGNATURE_BYTES),
                timestampMillis = long(),
                lastResort = bool(),
            ).also { expectEnd() }
        }

        private const val MAX_KEM_PRIVATE = 4096
    }
}
