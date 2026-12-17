package com.aether.core.sync.account

import com.aether.core.common.id.Ulid
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AccountRecordTest {
    private val user = Ulid.parse("01ARZ3NDEKTSV4RRFFQ69G5FAV")
    private val key = ByteArray(32) { it.toByte() }

    @Test
    fun `phone number survives the sealed record round trip and is redacted from toString`() {
        val record = AccountRecord(user, 1, true, "Ada", key, 42L, true, phoneE164 = "+14155550123")
        val decoded = AccountRecord.decode(record.encode())
        assertEquals("+14155550123", decoded.phoneE164)
        assertEquals("Ada", decoded.displayName)
        assertEquals("+14155550123", decoded.copy(displayName = "Grace").phoneE164)
        assertFalse(decoded.toString().contains("4155550123"))
    }

    @Test
    fun `version 1 records from before the phone field still open`() {
        val bytes = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use {
                it.writeByte(1)
                it.writeUTF(user.toString())
                it.writeByte(3)
                it.writeBoolean(false)
                it.writeBoolean(false)
                it.write(key)
                it.writeLong(7L)
                it.writeBoolean(false)
            }
        }.toByteArray()
        val decoded = AccountRecord.decode(bytes)
        assertEquals(3, decoded.deviceId)
        assertNull(decoded.phoneE164)
        assertArrayEquals(key, decoded.authPrivateKey)
    }

    @Test
    fun `passkey assertion options and responses follow WebAuthn JSON`() {
        val options = PasskeyAssertionOptions(byteArrayOf(1, 2, 3), "aether.example")
        val request = WebAuthnJson.requestOptions(options)
        assert(request.contains("\"challenge\":\"AQID\"")) { request }
        assert(request.contains("\"rpId\":\"aether.example\"")) { request }
        val response = """
            {"id":"AQ","rawId":"AQ","type":"public-key","response":{"clientDataJSON":"Ag","authenticatorData":"Aw","signature":"BA"}}
        """.trimIndent()
        val assertion = WebAuthnJson.assertion(response)
        assertArrayEquals(byteArrayOf(1), assertion.credentialId)
        assertArrayEquals(byteArrayOf(4), assertion.signature)
    }
}
