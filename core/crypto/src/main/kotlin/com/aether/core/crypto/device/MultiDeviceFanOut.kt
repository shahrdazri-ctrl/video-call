package com.aether.core.crypto.device

import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.crypto.session.CiphertextMessage
import com.aether.core.crypto.session.SessionManager
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter

/** Payload a device sends to its own sibling devices so they mirror outgoing messages (SelfSync). */
class SelfSyncPayload(val destinationAccountId: String, val timestampMillis: Long, val content: ByteArray) {
    fun serialize(): ByteArray = ByteWriter().byte(TAG).string(destinationAccountId).long(timestampMillis).bytes(content).toByteArray()

    companion object {
        private const val TAG = 0x53

        fun deserialize(bytes: ByteArray): SelfSyncPayload = ByteReader(bytes).run {
            if (byte() != TAG) throw MalformedDataException("self sync tag")
            SelfSyncPayload(string(), long(), bytes()).also { expectEnd() }
        }
    }
}

class DeviceEnvelope(val destination: ProtocolAddress, val message: CiphertextMessage, val isSelfSync: Boolean)

class FanOutResult(
    val envelopes: List<DeviceEnvelope>,
    /** Devices listed in a verified certificate for which no session exists yet: fetch bundles, then retry. */
    val missingSessions: List<ProtocolAddress>,
)

/**
 * Phase 051 — pairwise fan-out: one Double Ratchet session per (account, device). A message to a contact
 * is encrypted separately for each of their verified devices, and a [SelfSyncPayload] copy is encrypted
 * for each of our own other devices.
 */
class MultiDeviceFanOut(private val sessions: SessionManager) {
    suspend fun encrypt(
        recipientDevices: DeviceListCertificate,
        ownDevices: DeviceListCertificate,
        ownDeviceId: Int,
        content: ByteArray,
        timestampMillis: Long,
    ): FanOutResult {
        val envelopes = mutableListOf<DeviceEnvelope>()
        val missing = mutableListOf<ProtocolAddress>()
        for (deviceId in recipientDevices.deviceIds) {
            val address = ProtocolAddress(recipientDevices.accountId, deviceId)
            if (sessions.hasSession(address)) {
                envelopes += DeviceEnvelope(address, sessions.encrypt(address, content), isSelfSync = false)
            } else {
                missing += address
            }
        }
        val sync = SelfSyncPayload(recipientDevices.accountId, timestampMillis, content).serialize()
        for (deviceId in ownDevices.deviceIds.filter { it != ownDeviceId }) {
            val address = ProtocolAddress(ownDevices.accountId, deviceId)
            if (sessions.hasSession(address)) {
                envelopes += DeviceEnvelope(address, sessions.encrypt(address, sync), isSelfSync = true)
            } else {
                missing += address
            }
        }
        return FanOutResult(envelopes, missing)
    }
}
