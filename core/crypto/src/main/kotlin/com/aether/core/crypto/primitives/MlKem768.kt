package com.aether.core.crypto.primitives

import com.aether.core.crypto.InvalidKeyException
import java.security.SecureRandom
import org.bouncycastle.pqc.crypto.mlkem.MLKEMExtractor
import org.bouncycastle.pqc.crypto.mlkem.MLKEMGenerator
import org.bouncycastle.pqc.crypto.mlkem.MLKEMKeyGenerationParameters
import org.bouncycastle.pqc.crypto.mlkem.MLKEMKeyPairGenerator
import org.bouncycastle.pqc.crypto.mlkem.MLKEMParameters
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPrivateKeyParameters
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPublicKeyParameters

/** ML-KEM-768 (FIPS 203) via BouncyCastle's low-level `pqc.crypto.mlkem` API. */
object MlKem768 {
    const val PUBLIC_KEY_BYTES = 1184
    const val CIPHERTEXT_BYTES = 1088
    const val SHARED_SECRET_BYTES = 32

    private val params = MLKEMParameters.ml_kem_768

    fun generateKeyPair(random: SecureRandom = CryptoRandom.secure): MlKemKeyPair {
        val generator = MLKEMKeyPairGenerator()
        generator.init(MLKEMKeyGenerationParameters(random, params))
        val pair = generator.generateKeyPair()
        val priv = pair.private as MLKEMPrivateKeyParameters
        val pub = pair.public as MLKEMPublicKeyParameters
        return MlKemKeyPair(priv.encoded, pub.encoded)
    }

    fun encapsulate(publicKey: ByteArray, random: SecureRandom = CryptoRandom.secure): KemEncapsulation {
        if (publicKey.size != PUBLIC_KEY_BYTES) throw InvalidKeyException("ML-KEM-768 public key must be 1184 bytes")
        val pub = try {
            MLKEMPublicKeyParameters(params, publicKey)
        } catch (e: IllegalArgumentException) {
            throw InvalidKeyException("malformed ML-KEM public key", e)
        }
        val result = MLKEMGenerator(random).generateEncapsulated(pub)
        return KemEncapsulation(result.encapsulation, result.secret).also { result.destroy() }
    }

    /** FIPS 203 implicit rejection: a tampered ciphertext yields an unrelated (pseudo-random) secret. */
    fun decapsulate(privateKey: ByteArray, ciphertext: ByteArray): ByteArray {
        if (ciphertext.size != CIPHERTEXT_BYTES) throw InvalidKeyException("ML-KEM-768 ciphertext must be 1088 bytes")
        val priv = try {
            MLKEMPrivateKeyParameters(params, privateKey)
        } catch (e: IllegalArgumentException) {
            throw InvalidKeyException("malformed ML-KEM private key", e)
        }
        return MLKEMExtractor(priv).extractSecret(ciphertext)
    }
}
