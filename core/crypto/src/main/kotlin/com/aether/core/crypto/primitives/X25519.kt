package com.aether.core.crypto.primitives

import com.aether.core.crypto.InvalidKeyException
import java.security.SecureRandom
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters

/** X25519 ECDH (RFC 7748). All-zero shared secrets (low-order peer points) are rejected. */
object X25519 {
    const val KEY_BYTES = 32

    fun generateKeyPair(random: SecureRandom = CryptoRandom.secure): X25519KeyPair {
        val priv = X25519PrivateKeyParameters(random)
        return X25519KeyPair(priv.encoded, priv.generatePublicKey().encoded)
    }

    fun publicKeyOf(privateKey: ByteArray): ByteArray {
        checkLength(privateKey)
        return X25519PrivateKeyParameters(privateKey, 0).generatePublicKey().encoded
    }

    /** Computes the 32-byte shared secret. Caller must wipe the result after deriving keys. */
    fun agree(privateKey: ByteArray, peerPublicKey: ByteArray): ByteArray {
        checkLength(privateKey)
        checkLength(peerPublicKey)
        val agreement = X25519Agreement()
        agreement.init(X25519PrivateKeyParameters(privateKey, 0))
        val out = ByteArray(KEY_BYTES)
        try {
            agreement.calculateAgreement(X25519PublicKeyParameters(peerPublicKey, 0), out, 0)
        } catch (e: IllegalStateException) {
            throw InvalidKeyException("X25519 agreement produced the all-zero value", e)
        }
        return out
    }

    private fun checkLength(key: ByteArray) {
        if (key.size != KEY_BYTES) throw InvalidKeyException("X25519 keys must be 32 bytes")
    }
}
