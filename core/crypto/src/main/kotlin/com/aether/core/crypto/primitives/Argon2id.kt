package com.aether.core.crypto.primitives

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

/**
 * Argon2id (RFC 9106) password hashing / KDF.
 * Defaults follow RFC 9106 "second recommended option" scaled for phones: t=3, m=64 MiB, p=1.
 */
data class Argon2Params(
    val iterations: Int = 3,
    val memoryKiB: Int = 64 * 1024,
    val parallelism: Int = 1,
    val outputLength: Int = 32,
) {
    init {
        require(iterations >= 1 && memoryKiB >= 8 * parallelism && parallelism >= 1 && outputLength >= 4) { "invalid Argon2 parameters" }
    }

    companion object {
        val INTERACTIVE = Argon2Params()

        /** Recovery-key / backup derivation: larger memory since it runs rarely. */
        val BACKUP = Argon2Params(iterations = 4, memoryKiB = 128 * 1024)
    }
}

object Argon2id {
    const val MIN_SALT_BYTES = 16

    fun derive(
        password: ByteArray,
        salt: ByteArray,
        params: Argon2Params = Argon2Params.INTERACTIVE,
        secret: ByteArray? = null,
        associatedData: ByteArray? = null,
    ): ByteArray {
        require(salt.size >= 8) { "Argon2 salt must be at least 8 bytes" }
        val builder = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withIterations(params.iterations)
            .withMemoryAsKB(params.memoryKiB)
            .withParallelism(params.parallelism)
            .withSalt(salt)
        secret?.let(builder::withSecret)
        associatedData?.let(builder::withAdditional)
        val generator = Argon2BytesGenerator()
        generator.init(builder.build())
        return ByteArray(params.outputLength).also { generator.generateBytes(password, it) }
    }
}
