package com.aether.core.crypto.device

import com.aether.core.crypto.identity.IdentityKeyPair
import java.security.SecureRandom
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AccountDeviceKeysTest {
    private val random = SecureRandom()
    private val identity = IdentityKeyPair.generate(random)

    @Test
    fun `every device holding the identity derives the same key, separated per purpose`() {
        val companion = IdentityKeyPair.deserialize(identity.serialize())
        val keys = AccountDeviceKeys.Purpose.entries.map { AccountDeviceKeys.derive(identity, it) }
        AccountDeviceKeys.Purpose.entries.forEachIndexed { i, purpose ->
            assertArrayEquals(keys[i], AccountDeviceKeys.derive(companion, purpose))
        }
        assertEquals(keys.size, keys.map { it.toList() }.toSet().size)
        val stranger = AccountDeviceKeys.derive(IdentityKeyPair.generate(random), AccountDeviceKeys.Purpose.DeviceLabel)
        assertFalse(keys[0].contentEquals(stranger))
    }

    @Test
    fun `labels open only for the same account`() {
        val label = DeviceLabel("Pixel 9 Pro", DevicePlatformKind.Android)
        val sealed = label.seal(identity, random)
        assertEquals(label, DeviceLabel.open(IdentityKeyPair.deserialize(identity.serialize()), sealed))
        assertNull(DeviceLabel.open(IdentityKeyPair.generate(random), sealed))
        assertNull(DeviceLabel.open(identity, sealed.copyOf().also { it[it.size - 1] = (it.last() + 1).toByte() }))
        assertNull(DeviceLabel.open(identity, null))
    }
}
