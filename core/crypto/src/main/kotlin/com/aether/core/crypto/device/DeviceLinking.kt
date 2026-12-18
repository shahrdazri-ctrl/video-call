package com.aether.core.crypto.device

import com.aether.core.common.ConstantTime
import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.identity.IdentityKeyPair
import com.aether.core.crypto.primitives.AesGcm
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.Hkdf
import com.aether.core.crypto.primitives.X25519
import com.aether.core.crypto.primitives.X25519KeyPair
import com.aether.core.crypto.primitives.wipeAll
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import java.security.SecureRandom
import java.util.Base64

/** What the primary device hands to a new companion device (only ever sent encrypted). */
class ProvisionMessage(
    val identity: IdentityKeyPair,
    val accountId: String,
    val assignedDeviceId: Int,
    val profileKey: ByteArray,
    /** Opaque server-issued token proving the primary authorised this link. */
    val provisioningCode: ByteArray,
    val deviceList: DeviceListCertificate,
) {
    fun serialize(): ByteArray = ByteWriter().byte(VERSION).bytes(identity.serialize()).string(accountId).int(assignedDeviceId)
        .bytes(profileKey).bytes(provisioningCode).bytes(deviceList.serialize()).toByteArray()

    override fun toString() = "ProvisionMessage(device=$assignedDeviceId, identity=[REDACTED])"

    companion object {
        private const val VERSION = 1

        fun deserialize(bytes: ByteArray): ProvisionMessage = ByteReader(bytes).run {
            if (byte() != VERSION) throw MalformedDataException("provision message version")
            ProvisionMessage(
                IdentityKeyPair.deserialize(bytes()),
                string(),
                int(),
                bytes(64),
                bytes(1024),
                DeviceListCertificate.deserialize(bytes()),
            ).also { expectEnd() }
        }
    }
}

/**
 * Companion side of QR linking. The companion shows [qrContent] (its ephemeral X25519 key); the primary
 * scans it, ECDHs with its own ephemeral key and returns an encrypted [ProvisionMessage]. Both sides can
 * display [ProvisioningCrypto.verificationCode] so the user can confirm no one swapped the QR code.
 */
class ProvisioningSession private constructor(
    val provisioningId: ByteArray,
    private val ephemeral: X25519KeyPair,
) {
    val qrContent: String
        get() = QR_PREFIX + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(byteArrayOf(ProvisioningCrypto.VERSION) + provisioningId + ephemeral.publicKey)

    /** Opens the primary's envelope. @throws InvalidMessageException if tampered or not addressed to us. */
    fun open(envelope: ByteArray): Pair<ProvisionMessage, String> {
        val r = ByteReader(envelope)
        if (r.byte() != ProvisioningCrypto.VERSION.toInt()) throw InvalidMessageException("provisioning envelope version")
        val primaryEphemeral = r.raw(X25519.KEY_BYTES)
        val sealed = r.rest()
        val shared = X25519.agree(ephemeral.privateKey, primaryEphemeral)
        val (key, sas) = ProvisioningCrypto.keys(shared, provisioningId)
        val plaintext = try {
            AesGcm.open(key, sealed, ProvisioningCrypto.ad(provisioningId, ephemeral.publicKey, primaryEphemeral))
        } finally {
            wipeAll(key, shared)
        }
        val message = try {
            ProvisionMessage.deserialize(plaintext)
        } finally {
            wipeAll(plaintext)
        }
        return message to ProvisioningCrypto.verificationCode(sas)
    }

    fun destroy() = ephemeral.destroy()

    companion object {
        const val QR_PREFIX = "aether-link:"

        fun create(random: SecureRandom = CryptoRandom.secure) =
            ProvisioningSession(CryptoRandom.bytes(16, random), X25519.generateKeyPair(random))
    }
}

/** Parsed companion QR code (primary side). */
class LinkRequest(val provisioningId: ByteArray, val companionKey: ByteArray) {
    companion object {
        fun parse(qr: String): LinkRequest {
            if (!qr.startsWith(ProvisioningSession.QR_PREFIX)) throw MalformedDataException("not a link QR code")
            val bytes = try {
                Base64.getUrlDecoder().decode(qr.removePrefix(ProvisioningSession.QR_PREFIX))
            } catch (e: IllegalArgumentException) {
                throw MalformedDataException("invalid link QR encoding", e)
            }
            if (bytes.size != 1 + 16 + X25519.KEY_BYTES || bytes[0] != ProvisioningCrypto.VERSION) throw MalformedDataException("link QR")
            return LinkRequest(bytes.copyOfRange(1, 17), bytes.copyOfRange(17, bytes.size))
        }
    }
}

/** Phase 051 — primary-side provisioning plus shared KDF. */
object ProvisioningCrypto {
    const val VERSION: Byte = 1
    private const val INFO = "Aether_Device_Provisioning"

    /** Returns `envelope` for the companion and the 6-digit verification code to display. */
    fun seal(request: LinkRequest, message: ProvisionMessage, random: SecureRandom = CryptoRandom.secure): Pair<ByteArray, String> {
        val eph = X25519.generateKeyPair(random)
        val shared = X25519.agree(eph.privateKey, request.companionKey)
        val (key, sas) = keys(shared, request.provisioningId)
        val payload = message.serialize()
        val sealed = AesGcm.seal(key, payload, ad(request.provisioningId, request.companionKey, eph.publicKey), random)
        wipeAll(key, shared, payload)
        eph.destroy()
        return (byteArrayOf(VERSION) + eph.publicKey + sealed) to verificationCode(sas)
    }

    internal fun keys(shared: ByteArray, provisioningId: ByteArray): Pair<ByteArray, ByteArray> {
        val parts = Hkdf.deriveSplit(shared, provisioningId, INFO, 32, 32)
        return parts[0] to parts[1]
    }

    internal fun ad(id: ByteArray, companion: ByteArray, primary: ByteArray) = byteArrayOf(VERSION) + id + companion + primary

    /** Short authentication string both screens show (6 digits from the shared secret). */
    fun verificationCode(sas: ByteArray): String {
        val v = ((sas[0].toLong() and 0xFF) shl 24) or ((sas[1].toLong() and 0xFF) shl 16) or
            ((sas[2].toLong() and 0xFF) shl 8) or (sas[3].toLong() and 0xFF)
        wipeAll(sas)
        return "%06d".format(java.util.Locale.ROOT, v % 1_000_000)
    }

    fun codesMatch(a: String, b: String) = ConstantTime.equals(a.toByteArray(), b.toByteArray())
}
