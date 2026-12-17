package com.aether.core.crypto.device

import com.aether.core.common.log.SafeLogger
import com.aether.core.common.wipe
import com.aether.core.crypto.CryptoException
import com.aether.core.crypto.identity.IdentityKeyPair
import com.aether.core.crypto.primitives.AesGcm
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.Hkdf
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import java.security.SecureRandom

/**
 * Symmetric keys that every device of one account (they all hold the account identity after linking) can derive,
 * and nobody else can: HKDF over X25519(identity agreement private, identity agreement public). Used for data the
 * gateway stores or relays for the account's own devices: device labels (Phase 164), history-transfer chunks
 * (Phase 165) and self-sync state (Phase 166).
 */
object AccountDeviceKeys {
    enum class Purpose(val info: String) {
        DeviceLabel("Aether_DeviceLabel_v1"),
        HistoryTransfer("Aether_HistoryTransfer_v1"),
        SelfSync("Aether_SelfSync_v1"),
    }

    /** Caller wipes the returned key. */
    fun derive(identity: IdentityKeyPair, purpose: Purpose): ByteArray {
        val shared = identity.agree(identity.publicKey.agreementKey)
        return try {
            Hkdf.derive(shared, null, purpose.info, KEY_BYTES)
        } finally {
            shared.wipe()
        }
    }

    const val KEY_BYTES = 32
}

/** Platform of a linked device, as shown on the Linked Devices screen. */
enum class DevicePlatformKind(val code: Int) {
    Unknown(0),
    Android(1),
    Ios(2),
    Desktop(3),
    Web(4),
    ;

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code } ?: Unknown
    }
}

/** A device's human label (model name and platform), stored at the gateway only as `encrypted_name`. */
data class DeviceLabel(val name: String, val platform: DevicePlatformKind) {
    fun seal(identity: IdentityKeyPair, random: SecureRandom = CryptoRandom.secure): ByteArray {
        val key = AccountDeviceKeys.derive(identity, AccountDeviceKeys.Purpose.DeviceLabel)
        val plain = ByteWriter().byte(VERSION).string(name.take(MAX_NAME)).int(platform.code).toByteArray()
        return try {
            AesGcm.seal(key, plain, AD, random)
        } finally {
            key.wipe()
        }
    }

    companion object {
        private const val VERSION = 1
        private const val MAX_NAME = 64
        private const val TAG = "DeviceLabel"
        private val AD = "Aether_DeviceLabel".toByteArray()

        /** Opens a label sealed by any device of the account; null when it is missing or not ours. */
        fun open(identity: IdentityKeyPair, sealed: ByteArray?): DeviceLabel? {
            if (sealed == null || sealed.isEmpty()) return null
            val key = AccountDeviceKeys.derive(identity, AccountDeviceKeys.Purpose.DeviceLabel)
            return try {
                val reader = ByteReader(AesGcm.open(key, sealed, AD))
                if (reader.byte() != VERSION) return null
                DeviceLabel(reader.string(), DevicePlatformKind.of(reader.int()))
            } catch (e: CryptoException) {
                SafeLogger.w(TAG, e) { "device label is not sealed for this account" }
                null
            } finally {
                key.wipe()
            }
        }
    }
}
