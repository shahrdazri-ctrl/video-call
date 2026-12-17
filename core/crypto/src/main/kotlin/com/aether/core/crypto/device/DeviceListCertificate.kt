package com.aether.core.crypto.device

import com.aether.core.crypto.InvalidSignatureException
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.identity.IdentityKey
import com.aether.core.crypto.identity.IdentityKeyPair
import com.aether.core.crypto.primitives.Ed25519
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter

data class LinkedDevice(val deviceId: Int, val registrationId: Int, val addedAtMillis: Long)

/**
 * The account's authoritative device list, signed by the (shared) account identity key. Peers only
 * fan out to devices listed in a certificate that verifies and whose [version] never decreases, so a
 * malicious server cannot silently add a "ghost" device or roll back a removal.
 */
class DeviceListCertificate(
    val accountId: String,
    val identityKey: IdentityKey,
    val version: Long,
    val issuedAtMillis: Long,
    val devices: List<LinkedDevice>,
    val signature: ByteArray,
) {
    val deviceIds: List<Int> get() = devices.map { it.deviceId }

    internal fun signedBytes(): ByteArray = body(accountId, identityKey, version, issuedAtMillis, devices)

    fun serialize(): ByteArray = ByteWriter().bytes(signedBytes()).bytes(signature).toByteArray()

    /**
     * @param expectedIdentity the identity we already trust for this account.
     * @param lastSeenVersion highest version accepted before (rollback protection).
     */
    fun verify(expectedIdentity: IdentityKey, lastSeenVersion: Long?) {
        if (identityKey != expectedIdentity) throw InvalidSignatureException("device list identity mismatch")
        if (!identityKey.verify(signedBytes(), signature)) throw InvalidSignatureException("device list signature")
        if (lastSeenVersion != null && version < lastSeenVersion) throw InvalidSignatureException("device list rollback")
        if (devices.none { it.deviceId == PRIMARY_DEVICE_ID }) throw InvalidSignatureException("device list lacks primary")
    }

    companion object {
        const val PRIMARY_DEVICE_ID = 1
        private const val VERSION_TAG = "Aether_DeviceList_v1"

        fun issue(
            identity: IdentityKeyPair,
            accountId: String,
            version: Long,
            nowMillis: Long,
            devices: List<LinkedDevice>,
        ): DeviceListCertificate {
            require(devices.map { it.deviceId }.toSet().size == devices.size) { "duplicate device ids" }
            val sorted = devices.sortedBy { it.deviceId }
            val body = body(accountId, identity.publicKey, version, nowMillis, sorted)
            return DeviceListCertificate(accountId, identity.publicKey, version, nowMillis, sorted, identity.sign(body))
        }

        private fun body(accountId: String, key: IdentityKey, version: Long, issued: Long, devices: List<LinkedDevice>): ByteArray {
            val w = ByteWriter().string(VERSION_TAG).string(accountId).raw(key.serialize()).long(version).long(issued).int(devices.size)
            devices.forEach { w.int(it.deviceId).int(it.registrationId).long(it.addedAtMillis) }
            return w.toByteArray()
        }

        fun deserialize(bytes: ByteArray): DeviceListCertificate {
            val outer = ByteReader(bytes)
            val body = outer.bytes()
            val sig = outer.bytes(Ed25519.SIGNATURE_BYTES)
            outer.expectEnd()
            val r = ByteReader(body)
            if (r.string() != VERSION_TAG) throw MalformedDataException("device list tag")
            val account = r.string()
            val key = IdentityKey.deserialize(r.raw(IdentityKey.SERIALIZED_BYTES))
            val version = r.long()
            val issued = r.long()
            val n = r.int()
            if (n !in 1..MAX_DEVICES) throw MalformedDataException("device count")
            val devices = List(n) { LinkedDevice(r.int(), r.int(), r.long()) }
            r.expectEnd()
            return DeviceListCertificate(account, key, version, issued, devices, sig)
        }

        const val MAX_DEVICES = 16
    }
}
