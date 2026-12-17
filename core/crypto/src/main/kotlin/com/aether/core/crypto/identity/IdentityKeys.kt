package com.aether.core.crypto.identity

import com.aether.core.common.ConstantTime
import com.aether.core.common.toHex
import com.aether.core.crypto.InvalidKeyException
import com.aether.core.crypto.primitives.Ed25519
import com.aether.core.crypto.primitives.Sha
import com.aether.core.crypto.primitives.X25519
import com.aether.core.crypto.primitives.wipeAll
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import java.security.SecureRandom

/**
 * Public long-term identity: an Ed25519 signing key (signs prekeys, device lists, sender-key messages)
 * plus an X25519 agreement key (used in PQXDH DH1/DH2 and sealed sender). The 65-byte serialization
 * `0x01 || ed25519 || x25519` is what safety numbers, PQXDH associated data and key transparency hash.
 */
class IdentityKey(signingKey: ByteArray, agreementKey: ByteArray) {
    val signingKey: ByteArray = signingKey.copyOf()
    val agreementKey: ByteArray = agreementKey.copyOf()

    init {
        if (signingKey.size != Ed25519.PUBLIC_KEY_BYTES || agreementKey.size != X25519.KEY_BYTES) {
            throw InvalidKeyException("identity key components must be 32 bytes")
        }
    }

    fun serialize(): ByteArray = byteArrayOf(TYPE) + signingKey + agreementKey

    fun verify(message: ByteArray, signature: ByteArray): Boolean = Ed25519.verify(signingKey, message, signature)

    /** Short, non-secret fingerprint for logs/diagnostics (first 8 bytes of SHA-256). */
    fun shortFingerprint(): String = Sha.sha256(serialize()).copyOf(8).toHex()

    override fun equals(other: Any?): Boolean = other is IdentityKey && ConstantTime.equals(serialize(), other.serialize())

    override fun hashCode(): Int = serialize().contentHashCode()

    override fun toString(): String = "IdentityKey(${shortFingerprint()})"

    companion object {
        const val TYPE: Byte = 0x01
        const val SERIALIZED_BYTES = 65

        fun deserialize(bytes: ByteArray): IdentityKey {
            if (bytes.size != SERIALIZED_BYTES || bytes[0] != TYPE) throw InvalidKeyException("malformed identity key")
            return IdentityKey(bytes.copyOfRange(1, 33), bytes.copyOfRange(33, 65))
        }
    }
}

/** The local identity key pair. Private halves never leave the hardware-sealed store unencrypted. */
class IdentityKeyPair(
    val publicKey: IdentityKey,
    private val signingPrivate: ByteArray,
    private val agreementPrivate: ByteArray,
) {
    init {
        if (signingPrivate.size != Ed25519.PRIVATE_KEY_BYTES || agreementPrivate.size != X25519.KEY_BYTES) {
            throw InvalidKeyException("identity private keys must be 32 bytes")
        }
    }

    fun sign(message: ByteArray): ByteArray = Ed25519.sign(signingPrivate, message)

    /** X25519 with the identity agreement key. Caller wipes the result. */
    fun agree(peerPublic: ByteArray): ByteArray = X25519.agree(agreementPrivate, peerPublic)

    fun serialize(): ByteArray = ByteWriter()
        .byte(VERSION)
        .raw(publicKey.serialize())
        .raw(signingPrivate)
        .raw(agreementPrivate)
        .toByteArray()

    fun destroy() = wipeAll(signingPrivate, agreementPrivate)

    override fun toString(): String = "IdentityKeyPair(public=$publicKey, private=[REDACTED])"

    companion object {
        private const val VERSION = 1

        fun generate(random: SecureRandom): IdentityKeyPair {
            val sig = Ed25519.generateKeyPair(random)
            val dh = X25519.generateKeyPair(random)
            return IdentityKeyPair(IdentityKey(sig.publicKey, dh.publicKey), sig.privateKey, dh.privateKey)
        }

        fun deserialize(bytes: ByteArray): IdentityKeyPair {
            val r = ByteReader(bytes)
            if (r.byte() != VERSION) throw InvalidKeyException("unknown identity key pair version")
            val pub = IdentityKey.deserialize(r.raw(IdentityKey.SERIALIZED_BYTES))
            val sigPriv = r.raw(Ed25519.PRIVATE_KEY_BYTES)
            val dhPriv = r.raw(X25519.KEY_BYTES)
            r.expectEnd()
            if (!ConstantTime.equals(Ed25519.publicKeyOf(sigPriv), pub.signingKey) ||
                !ConstantTime.equals(X25519.publicKeyOf(dhPriv), pub.agreementKey)
            ) {
                throw InvalidKeyException("identity key pair halves do not match")
            }
            return IdentityKeyPair(pub, sigPriv, dhPriv)
        }
    }
}

/** A peer device: account identifier (opaque service id, never a phone number) + device id. */
data class ProtocolAddress(val name: String, val deviceId: Int) {
    init {
        require(name.isNotEmpty() && name.length <= MAX_NAME) { "invalid address name" }
        require(deviceId in 1..MAX_DEVICE_ID) { "invalid device id" }
    }

    /** Stable storage key; hashed so file names never expose account ids. */
    fun storageKey(): String = Sha.sha256(serialize()).copyOf(16).toHex()

    fun serialize(): ByteArray = ByteWriter().string(name).int(deviceId).toByteArray()

    override fun toString(): String = "ProtocolAddress(${storageKey().take(8)}…/$deviceId)"

    companion object {
        const val MAX_NAME = 256
        const val MAX_DEVICE_ID = 127

        fun deserialize(bytes: ByteArray): ProtocolAddress = ByteReader(bytes).run { ProtocolAddress(string(MAX_NAME * 4), int()) }

        fun read(reader: ByteReader): ProtocolAddress = ProtocolAddress(reader.string(MAX_NAME * 4), reader.int())
    }
}

/** Canonical type-prefixed public key encodings — the exact bytes that prekey signatures cover. */
object KeyEncoding {
    const val X25519_TYPE: Byte = 0x05
    const val ML_KEM_768_TYPE: Byte = 0x0A

    fun x25519(publicKey: ByteArray): ByteArray = byteArrayOf(X25519_TYPE) + publicKey

    fun mlKem768(publicKey: ByteArray): ByteArray = byteArrayOf(ML_KEM_768_TYPE) + publicKey
}
