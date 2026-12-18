package com.aether.core.sync.outbox

import com.aether.core.common.id.Ulid
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.crypto.session.CiphertextMessage
import com.aether.core.crypto.session.SessionManager
import com.aether.core.database.dao.DeviceDao
import com.aether.core.network.codec.ZstdDictionaryCompressor
import com.aether.core.network.relay.DeviceCredentials
import com.aether.core.proto.WireIds.toByteString
import com.aether.core.proto.wire.EncryptedMessage
import com.aether.core.proto.wire.encryptedMessage
import com.google.protobuf.ByteString

/** One recipient device; [ALL_DEVICES] stands for "every device of [userId]" (device directory not known yet). */
data class DeviceAddress(val userId: String, val deviceId: Int) {
    companion object {
        const val ALL_DEVICES = 0
    }
}

sealed interface SealResult {
    /** Per-device envelopes, all carrying the same relay message id. */
    class Sealed(val envelopes: List<EncryptedMessage>) : SealResult

    /**
     * No ratchet session with these devices yet: their prekey bundles must be fetched first. A recipient whose devices
     * are not known locally yet is reported once with [DeviceAddress.ALL_DEVICES].
     */
    class MissingSessions(val devices: List<DeviceAddress>) : SealResult

    /** No recipient has an active device (unregistered account): permanent. */
    data object NoDevices : SealResult

    /**
     * A prerequisite is still in flight (e.g. a Sender Key distribution was not acknowledged by the relay): retry with
     * backoff. [code] is machine-readable and recorded as the row's last error.
     */
    class Deferred(val code: String) : SealResult
}

/** Turns a stored [OutboxPayload.Envelope] into wire envelopes at send time. */
fun interface OutboundEnvelopeSealer {
    suspend fun seal(payload: OutboxPayload.Envelope): SealResult
}

/**
 * Production sealer: compresses `Content` with the chat_v1 Zstd dictionary (before encryption, where it still
 * compresses), then encrypts it pairwise for every active device of every recipient plus the sender's other devices
 * ([OutboxPayload.Envelope.selfSync]). Group sends fan out pairwise too, stamped with the group id.
 */
class SessionEnvelopeSealer(
    private val sessions: SessionManager,
    private val devices: DeviceDao,
    private val credentials: DeviceCredentials,
    private val compressor: ZstdDictionaryCompressor,
) : OutboundEnvelopeSealer {
    override suspend fun seal(payload: OutboxPayload.Envelope): SealResult {
        val self = credentials.userId().toString()
        val selfDevice = credentials.deviceId()
        val undiscovered = mutableListOf<DeviceAddress>()
        val targets = buildList {
            payload.recipients.distinct().filter { it != self }.forEach { user ->
                val active = devices.activeDevices(user)
                if (active.isEmpty()) undiscovered += DeviceAddress(user, DeviceAddress.ALL_DEVICES)
                active.forEach { add(DeviceAddress(user, it.deviceId)) }
            }
            if (payload.selfSync) {
                devices.activeDevices(self).filter { it.deviceId != selfDevice }.forEach { add(DeviceAddress(self, it.deviceId)) }
            }
        }
        val missing = undiscovered + targets.filterNot { sessions.hasSession(ProtocolAddress(it.userId, it.deviceId)) }
        if (missing.isNotEmpty()) return SealResult.MissingSessions(missing)
        if (targets.isEmpty()) return if (payload.recipients.isEmpty()) SealResult.Sealed(emptyList()) else SealResult.NoDevices

        val plaintext = compressor.encode(payload.content)
        val envelopes = targets.map { target ->
            val ciphertext = sessions.encrypt(ProtocolAddress(target.userId, target.deviceId), plaintext)
            encryptedMessage {
                id = payload.envelopeId.toByteString()
                recipient = Ulid.parse(target.userId).toByteString()
                recipientDevice = target.deviceId
                type = when (ciphertext) {
                    is CiphertextMessage.PreKey -> EncryptedMessage.Type.PREKEY
                    is CiphertextMessage.Whisper -> EncryptedMessage.Type.CIPHERTEXT
                }
                this.ciphertext = ByteString.copyFrom(ciphertext.serialize())
                flags = payload.flags
                payload.groupId?.let { groupId = it.toByteString() }
                deliverAt = payload.deliverAtMillis
                expiresAt = payload.expiresAtMillis
            }
        }
        return SealResult.Sealed(envelopes)
    }
}
