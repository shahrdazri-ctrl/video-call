package com.aether.core.crypto.primitives

import com.aether.core.common.wipe

/** A raw asymmetric key pair. [destroy] zeroizes the private half. `toString` never prints key bytes. */
sealed class RawKeyPair(val privateKey: ByteArray, val publicKey: ByteArray) {
    fun destroy() = privateKey.wipe()

    override fun toString(): String = "${javaClass.simpleName}(public=${publicKey.size}B, private=[REDACTED])"
}

class X25519KeyPair(privateKey: ByteArray, publicKey: ByteArray) : RawKeyPair(privateKey, publicKey) {
    init {
        require(privateKey.size == X25519.KEY_BYTES && publicKey.size == X25519.KEY_BYTES) { "X25519 keys are 32 bytes" }
    }
}

class Ed25519KeyPair(privateKey: ByteArray, publicKey: ByteArray) : RawKeyPair(privateKey, publicKey) {
    init {
        require(privateKey.size == Ed25519.PRIVATE_KEY_BYTES && publicKey.size == Ed25519.PUBLIC_KEY_BYTES) {
            "Ed25519 keys are 32 bytes"
        }
    }
}

class MlKemKeyPair(privateKey: ByteArray, publicKey: ByteArray) : RawKeyPair(privateKey, publicKey) {
    init {
        require(publicKey.size == MlKem768.PUBLIC_KEY_BYTES) { "ML-KEM-768 public key is 1184 bytes" }
    }
}

/** Result of an ML-KEM encapsulation: send [ciphertext], keep [sharedSecret] (wipe after use). */
class KemEncapsulation(val ciphertext: ByteArray, val sharedSecret: ByteArray) {
    override fun toString(): String = "KemEncapsulation(ciphertext=${ciphertext.size}B, secret=[REDACTED])"
}

/** Wipes every given array (null-tolerant). */
fun wipeAll(vararg arrays: ByteArray?) = arrays.forEach { it?.wipe() }
