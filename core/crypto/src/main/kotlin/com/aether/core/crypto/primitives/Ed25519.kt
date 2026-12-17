package com.aether.core.crypto.primitives

import com.aether.core.crypto.InvalidKeyException
import java.security.SecureRandom
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

/** Ed25519 (RFC 8032, pure mode) via BouncyCastle's lightweight API. */
object Ed25519 {
    const val PRIVATE_KEY_BYTES = 32
    const val PUBLIC_KEY_BYTES = 32
    const val SIGNATURE_BYTES = 64

    fun generateKeyPair(random: SecureRandom = CryptoRandom.secure): Ed25519KeyPair {
        val priv = Ed25519PrivateKeyParameters(random)
        return Ed25519KeyPair(priv.encoded, priv.generatePublicKey().encoded)
    }

    fun publicKeyOf(privateKey: ByteArray): ByteArray = privateParams(privateKey).generatePublicKey().encoded

    fun sign(privateKey: ByteArray, message: ByteArray): ByteArray {
        val signer = Ed25519Signer()
        signer.init(true, privateParams(privateKey))
        signer.update(message, 0, message.size)
        return signer.generateSignature()
    }

    /** Returns false (never throws) for malformed keys or signatures. */
    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != PUBLIC_KEY_BYTES || signature.size != SIGNATURE_BYTES) return false
        return try {
            val verifier = Ed25519Signer()
            verifier.init(false, Ed25519PublicKeyParameters(publicKey, 0))
            verifier.update(message, 0, message.size)
            verifier.verifySignature(signature)
        } catch (expected: IllegalArgumentException) {
            false
        }
    }

    private fun privateParams(privateKey: ByteArray): Ed25519PrivateKeyParameters {
        if (privateKey.size != PRIVATE_KEY_BYTES) throw InvalidKeyException("Ed25519 private key must be 32 bytes")
        return Ed25519PrivateKeyParameters(privateKey, 0)
    }
}
