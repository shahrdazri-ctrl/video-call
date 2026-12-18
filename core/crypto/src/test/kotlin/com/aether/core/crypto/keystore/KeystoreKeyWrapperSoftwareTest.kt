package com.aether.core.crypto.keystore

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import androidx.test.core.app.ApplicationProvider
import com.aether.core.common.result.AppError
import com.aether.core.common.result.AppResult
import com.aether.core.crypto.DuplicateMessageException
import com.aether.core.crypto.InvalidKeyException
import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.InvalidPreKeyException
import com.aether.core.crypto.InvalidSignatureException
import com.aether.core.crypto.KeyStoreFailureException
import com.aether.core.crypto.KeyStoreFailureException.Reason
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.NoSessionException
import com.aether.core.crypto.UntrustedIdentityException
import com.aether.core.crypto.WrongBackupKeyException
import com.aether.core.crypto.cryptoResult
import com.aether.core.crypto.toAppError
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The software-reachable parts of the Keystore layer: blob framing of [KeystoreKeyWrapper] with an already
 * initialised cipher (as handed over by a BiometricPrompt CryptoObject), error translation, and the shared
 * crypto-error mapping. Key generation itself needs the device's AndroidKeyStore and is not exercised here.
 */
@RunWith(RobolectricTestRunner::class)
class KeystoreKeyWrapperSoftwareTest {
    private val manager = HardwareKeyManager(ApplicationProvider.getApplicationContext())
    private val wrapper = manager.wrapper(MasterKeySpec.VAULT_BIOMETRIC)
    private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun encrypt() = Cipher.getInstance(HardwareKeyManager.TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }

    private fun decrypt(blob: ByteArray) = Cipher.getInstance(HardwareKeyManager.TRANSFORMATION).apply {
        init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(KeyWrapper.TAG_BITS, blob.copyOfRange(1, 1 + KeyWrapper.IV_BYTES)))
    }

    @Test
    fun wrappedBlobsAreVersionedCarryTheIvAndRoundTrip() {
        val secret = ByteArray(32) { it.toByte() }
        val blob = wrapper.wrapWith(encrypt(), secret, "vault".toByteArray())
        assertEquals(KeyWrapper.BLOB_VERSION, blob[0].toInt())
        assertEquals(1 + KeyWrapper.IV_BYTES + secret.size + KeyWrapper.TAG_BITS / 8, blob.size)
        assertArrayEquals(secret, wrapper.unwrapWith(decrypt(blob), blob, "vault".toByteArray()))
    }

    @Test
    fun tamperingOrWrongAssociatedDataIsReportedAsCorruption() {
        val blob = wrapper.wrapWith(encrypt(), byteArrayOf(1, 2, 3), "a".toByteArray())
        val wrongAad = assertThrows(KeyStoreFailureException::class.java) { wrapper.unwrapWith(decrypt(blob), blob, "b".toByteArray()) }
        assertEquals(Reason.CORRUPTED, wrongAad.reason)
        val flipped = blob.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertEquals(
            Reason.CORRUPTED,
            assertThrows(KeyStoreFailureException::class.java) { wrapper.unwrapWith(decrypt(flipped), flipped, "a".toByteArray()) }.reason,
        )
    }

    @Test
    fun malformedBlobsAreRejectedBeforeTheKeystoreIsTouched() {
        listOf(byteArrayOf(), byteArrayOf(1, 2), ByteArray(1 + KeyWrapper.IV_BYTES) { 9 }).forEach { blob ->
            val error = assertThrows(KeyStoreFailureException::class.java) { manager.decryptCipher(MasterKeySpec.STORAGE, blob) }
            assertEquals(Reason.CORRUPTED, error.reason)
        }
    }

    @Test
    fun platformFailuresAreTranslatedToTypedReasons() {
        fun reasonOf(error: Exception) = assertThrows(KeyStoreFailureException::class.java) { manager.translate { throw error } }.reason
        assertEquals(Reason.KEY_INVALIDATED, reasonOf(KeyPermanentlyInvalidatedException()))
        assertEquals(Reason.USER_NOT_AUTHENTICATED, reasonOf(UserNotAuthenticatedException()))
        assertEquals(Reason.CORRUPTED, reasonOf(javax.crypto.AEADBadTagException()))
        assertEquals(Reason.UNAVAILABLE, reasonOf(GeneralSecurityException("x")))
        assertEquals(Reason.UNAVAILABLE, reasonOf(ProviderException("x")))
        assertEquals(7, manager.translate { 7 })
    }

    @Test
    fun masterKeySpecsAndPolicies() {
        assertEquals("aether.master.storage.v1", MasterKeySpec.STORAGE.alias)
        assertEquals(UserAuthPolicy.None, MasterKeySpec.STORAGE.authPolicy)
        assertEquals(UserAuthPolicy.PerUseBiometric, MasterKeySpec.VAULT_BIOMETRIC.authPolicy)
        val timed = UserAuthPolicy.TimeBound(30)
        assertEquals(true, timed.allowDeviceCredential)
        assertEquals(timed, MasterKeySpec("x", timed).authPolicy)
    }

    @Test
    fun cryptoFailuresMapOntoAppErrors() {
        assertEquals(AppError.Crypto.InvalidSignature, InvalidSignatureException("s").toAppError())
        assertEquals(AppError.Crypto.UntrustedIdentity, UntrustedIdentityException("u").toAppError())
        assertEquals(AppError.Crypto.NoSession, NoSessionException("n").toAppError())
        assertEquals(AppError.Crypto.DuplicateMessage(4), DuplicateMessageException(4).toAppError())
        assertEquals(AppError.Crypto.KeyStore("keystore unavailable"), KeyStoreFailureException(Reason.UNAVAILABLE).toAppError())
        listOf(
            InvalidMessageException("m"),
            MalformedDataException("d"),
            InvalidKeyException("k"),
            InvalidPreKeyException("p"),
            WrongBackupKeyException(),
        ).forEach { assertEquals(AppError.Crypto.DecryptionFailed, it.toAppError()) }

        assertEquals(AppResult.Ok(1), cryptoResult { 1 })
        assertEquals(AppResult.Err(AppError.Crypto.NoSession), cryptoResult { throw NoSessionException("none") })
    }
}
