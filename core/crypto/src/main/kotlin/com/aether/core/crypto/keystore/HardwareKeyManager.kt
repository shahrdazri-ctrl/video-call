package com.aether.core.crypto.keystore

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import com.aether.core.common.log.SafeLogger
import com.aether.core.crypto.KeyStoreFailureException
import com.aether.core.crypto.KeyStoreFailureException.Reason
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** How a master key is bound to user presence. */
sealed interface UserAuthPolicy {
    /** Usable whenever the device is unlocked (default for the DB passphrase so background sync works). */
    data object None : UserAuthPolicy

    /** Usable for [validitySeconds] after a successful biometric/credential authentication. */
    data class TimeBound(val validitySeconds: Int, val allowDeviceCredential: Boolean = true) : UserAuthPolicy

    /** Every use requires a [androidx.biometric.BiometricPrompt.CryptoObject] (strong biometric only). */
    data object PerUseBiometric : UserAuthPolicy
}

/** A named master key definition. */
data class MasterKeySpec(val alias: String, val authPolicy: UserAuthPolicy = UserAuthPolicy.None) {
    companion object {
        /** Wraps the SQLCipher passphrase and the at-rest crypto stores (identity, prekeys, sessions). */
        val STORAGE = MasterKeySpec("aether.master.storage.v1")

        /** Optional biometric-bound key for the locked vault. */
        val VAULT_BIOMETRIC = MasterKeySpec("aether.master.vault.v1", UserAuthPolicy.PerUseBiometric)
    }
}

enum class KeySecurityLevel { STRONGBOX, TRUSTED_ENVIRONMENT, SOFTWARE, UNKNOWN }

/**
 * Phase 041 — owner of all Android Keystore master keys.
 *
 * Keys are AES-256-GCM, non-exportable, randomized-IV only. StrongBox is requested whenever the device
 * advertises [PackageManager.FEATURE_STRONGBOX_KEYSTORE]; if key generation then fails with
 * `StrongBoxUnavailableException` (a [ProviderException]) the key is generated in the TEE instead.
 */
@Singleton
class HardwareKeyManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val keyStore: KeyStore by lazy { KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) } }

    @Synchronized
    fun getOrCreateKey(spec: MasterKeySpec): SecretKey {
        (keyStore.getKey(spec.alias, null) as? SecretKey)?.let { return it }
        val preferStrongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        if (preferStrongBox) {
            try {
                return generate(spec, strongBox = true)
            } catch (e: ProviderException) {
                SafeLogger.w(TAG, e) { "StrongBox unavailable, falling back to TEE" }
            }
        }
        return generate(spec, strongBox = false)
    }

    /** A [KeyWrapper] backed by the hardware key for [spec]. */
    fun wrapper(spec: MasterKeySpec): KeystoreKeyWrapper = KeystoreKeyWrapper(this, spec)

    /** Initialized encrypt cipher (for wrapping through a BiometricPrompt CryptoObject). */
    fun encryptCipher(spec: MasterKeySpec): Cipher = translate {
        Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, getOrCreateKey(spec)) }
    }

    /** Initialized decrypt cipher for [wrapped] (for unwrapping through a BiometricPrompt CryptoObject). */
    fun decryptCipher(spec: MasterKeySpec, wrapped: ByteArray): Cipher = translate {
        if (wrapped.size < 1 + KeyWrapper.IV_BYTES || wrapped[0].toInt() != KeyWrapper.BLOB_VERSION) {
            throw KeyStoreFailureException(Reason.CORRUPTED)
        }
        val iv = wrapped.copyOfRange(1, 1 + KeyWrapper.IV_BYTES)
        Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, getOrCreateKey(spec), GCMParameterSpec(KeyWrapper.TAG_BITS, iv))
        }
    }

    fun securityLevel(spec: MasterKeySpec): KeySecurityLevel = try {
        val key = getOrCreateKey(spec)
        val info = SecretKeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE).getKeySpec(key, KeyInfo::class.java) as KeyInfo
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> KeySecurityLevel.STRONGBOX
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> KeySecurityLevel.TRUSTED_ENVIRONMENT
                KeyProperties.SECURITY_LEVEL_SOFTWARE -> KeySecurityLevel.SOFTWARE
                else -> KeySecurityLevel.UNKNOWN
            }
        } else {
            @Suppress("DEPRECATION")
            if (info.isInsideSecureHardware) KeySecurityLevel.TRUSTED_ENVIRONMENT else KeySecurityLevel.SOFTWARE
        }
    } catch (e: GeneralSecurityException) {
        SafeLogger.w(TAG, e) { "cannot query key security level" }
        KeySecurityLevel.UNKNOWN
    }

    @Synchronized
    fun deleteKey(spec: MasterKeySpec) {
        if (keyStore.containsAlias(spec.alias)) keyStore.deleteEntry(spec.alias)
    }

    fun hasKey(spec: MasterKeySpec): Boolean = keyStore.containsAlias(spec.alias)

    private fun generate(spec: MasterKeySpec, strongBox: Boolean): SecretKey {
        val builder = KeyGenParameterSpec.Builder(spec.alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS)
            .setRandomizedEncryptionRequired(true)
        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) builder.setIsStrongBoxBacked(true)
        applyAuthPolicy(builder, spec.authPolicy)
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(builder.build())
        return generator.generateKey()
    }

    private fun applyAuthPolicy(builder: KeyGenParameterSpec.Builder, policy: UserAuthPolicy) {
        when (policy) {
            UserAuthPolicy.None -> Unit
            is UserAuthPolicy.TimeBound -> {
                builder.setUserAuthenticationRequired(true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val types = KeyProperties.AUTH_BIOMETRIC_STRONG or
                        (if (policy.allowDeviceCredential) KeyProperties.AUTH_DEVICE_CREDENTIAL else 0)
                    builder.setUserAuthenticationParameters(policy.validitySeconds, types)
                } else {
                    @Suppress("DEPRECATION")
                    builder.setUserAuthenticationValidityDurationSeconds(policy.validitySeconds)
                }
            }
            UserAuthPolicy.PerUseBiometric -> {
                builder.setUserAuthenticationRequired(true)
                builder.setInvalidatedByBiometricEnrollment(true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                } else {
                    @Suppress("DEPRECATION")
                    builder.setUserAuthenticationValidityDurationSeconds(-1)
                }
            }
        }
    }

    internal inline fun <T> translate(block: () -> T): T = try {
        block()
    } catch (e: KeyPermanentlyInvalidatedException) {
        throw KeyStoreFailureException(Reason.KEY_INVALIDATED, e)
    } catch (e: UserNotAuthenticatedException) {
        throw KeyStoreFailureException(Reason.USER_NOT_AUTHENTICATED, e)
    } catch (e: javax.crypto.AEADBadTagException) {
        throw KeyStoreFailureException(Reason.CORRUPTED, e)
    } catch (e: GeneralSecurityException) {
        throw KeyStoreFailureException(Reason.UNAVAILABLE, e)
    } catch (e: ProviderException) {
        throw KeyStoreFailureException(Reason.UNAVAILABLE, e)
    }

    internal companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val TAG = "HardwareKeyManager"
    }
}

/** [KeyWrapper] whose key never leaves the Keystore/StrongBox. */
class KeystoreKeyWrapper internal constructor(
    private val manager: HardwareKeyManager,
    private val spec: MasterKeySpec,
) : KeyWrapper {
    override fun wrap(plaintext: ByteArray, associatedData: ByteArray): ByteArray =
        wrapWith(manager.encryptCipher(spec), plaintext, associatedData)

    override fun unwrap(wrapped: ByteArray, associatedData: ByteArray): ByteArray =
        unwrapWith(manager.decryptCipher(spec, wrapped), wrapped, associatedData)

    /** Wraps with an already-authenticated cipher (from a BiometricPrompt CryptoObject). */
    fun wrapWith(cipher: Cipher, plaintext: ByteArray, associatedData: ByteArray): ByteArray = manager.translate {
        cipher.updateAAD(associatedData)
        val ct = cipher.doFinal(plaintext)
        val iv = cipher.iv
        check(iv.size == KeyWrapper.IV_BYTES) { "unexpected GCM IV length" }
        byteArrayOf(KeyWrapper.BLOB_VERSION.toByte()) + iv + ct
    }

    /** Unwraps with an already-authenticated cipher initialised by [HardwareKeyManager.decryptCipher]. */
    fun unwrapWith(cipher: Cipher, wrapped: ByteArray, associatedData: ByteArray): ByteArray = manager.translate {
        cipher.updateAAD(associatedData)
        cipher.doFinal(wrapped, 1 + KeyWrapper.IV_BYTES, wrapped.size - 1 - KeyWrapper.IV_BYTES)
    }
}
