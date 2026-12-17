package com.aether.core.crypto.sealed

import com.aether.core.crypto.InvalidSignatureException
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.identity.IdentityKey
import com.aether.core.crypto.primitives.Ed25519
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter

/** Server signing key, certified by the pinned trust root (rotatable without an app update). */
class ServerCertificate(val keyId: Int, val serverKey: ByteArray, val signature: ByteArray) {
    internal fun body() = ByteWriter().string(TAG).int(keyId).raw(serverKey).toByteArray()

    fun verify(trustRoot: ByteArray) {
        if (!Ed25519.verify(trustRoot, body(), signature)) throw InvalidSignatureException("server certificate")
    }

    fun serialize(): ByteArray = ByteWriter().int(keyId).raw(serverKey).bytes(signature).toByteArray()

    companion object {
        private const val TAG = "Aether_ServerCertificate_v1"

        /** Issued offline by the trust-root holder. */
        fun issue(trustRootPrivate: ByteArray, keyId: Int, serverKey: ByteArray): ServerCertificate {
            val unsigned = ServerCertificate(keyId, serverKey, ByteArray(0))
            return ServerCertificate(keyId, serverKey, Ed25519.sign(trustRootPrivate, unsigned.body()))
        }

        fun read(r: ByteReader) = ServerCertificate(r.int(), r.raw(Ed25519.PUBLIC_KEY_BYTES), r.bytes(Ed25519.SIGNATURE_BYTES))
    }
}

/**
 * Short-lived server attestation "account X device Y owns identity key K". Carried *inside* the sealed
 * envelope, so only the recipient learns who sent a message.
 */
class SenderCertificate(
    val senderAccountId: String,
    val senderDeviceId: Int,
    val senderIdentity: IdentityKey,
    val expiresAtMillis: Long,
    val server: ServerCertificate,
    val signature: ByteArray,
) {
    internal fun body() = ByteWriter().string(TAG).string(senderAccountId).int(senderDeviceId).raw(senderIdentity.serialize())
        .long(expiresAtMillis).bytes(server.serialize()).toByteArray()

    /** Verifies the chain trust root → server key → sender certificate and the expiry. */
    fun validate(trustRoot: ByteArray, nowMillis: Long) {
        server.verify(trustRoot)
        if (!Ed25519.verify(server.serverKey, body(), signature)) throw InvalidSignatureException("sender certificate")
        if (nowMillis > expiresAtMillis) throw InvalidSignatureException("sender certificate expired")
    }

    fun serialize(): ByteArray = ByteWriter().bytes(body()).bytes(signature).toByteArray()

    companion object {
        private const val TAG = "Aether_SenderCertificate_v1"

        fun issue(
            serverPrivate: ByteArray,
            server: ServerCertificate,
            senderAccountId: String,
            senderDeviceId: Int,
            senderIdentity: IdentityKey,
            expiresAtMillis: Long,
        ): SenderCertificate {
            val unsigned = SenderCertificate(senderAccountId, senderDeviceId, senderIdentity, expiresAtMillis, server, ByteArray(0))
            return SenderCertificate(
                senderAccountId, senderDeviceId, senderIdentity, expiresAtMillis, server, Ed25519.sign(serverPrivate, unsigned.body()),
            )
        }

        fun deserialize(bytes: ByteArray): SenderCertificate {
            val outer = ByteReader(bytes)
            val body = outer.bytes()
            val signature = outer.bytes(Ed25519.SIGNATURE_BYTES)
            outer.expectEnd()
            val r = ByteReader(body)
            if (r.string() != TAG) throw MalformedDataException("sender certificate tag")
            val cert = SenderCertificate(
                senderAccountId = r.string(),
                senderDeviceId = r.int(),
                senderIdentity = IdentityKey.deserialize(r.raw(IdentityKey.SERIALIZED_BYTES)),
                expiresAtMillis = r.long(),
                server = ServerCertificate.read(ByteReader(r.bytes())),
                signature = signature,
            )
            r.expectEnd()
            return cert
        }
    }
}
