package com.aether.core.crypto.backup

import com.aether.core.crypto.InvalidKeyException
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.primitives.Argon2Params
import com.aether.core.crypto.primitives.Argon2id
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.Hkdf
import com.aether.core.crypto.primitives.wipeAll
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import java.security.SecureRandom

/** How the backup master key was derived; stored unencrypted in every backup header. */
class KdfDescriptor(val type: Type, val salt: ByteArray, val params: Argon2Params) {
    enum class Type(val code: Int) { RECOVERY_KEY_ARGON2ID(1), PASSKEY_PRF(2) }

    fun serialize(): ByteArray = ByteWriter().byte(type.code).raw(salt).int(params.iterations).int(params.memoryKiB)
        .int(params.parallelism).toByteArray()

    companion object {
        const val SALT_BYTES = 16

        fun read(r: ByteReader): KdfDescriptor {
            val code = r.byte()
            val type = Type.entries.firstOrNull { it.code == code } ?: throw MalformedDataException("unknown backup kdf")
            val salt = r.raw(SALT_BYTES)
            val params = try {
                Argon2Params(r.int(), r.int(), r.int(), 32)
            } catch (e: IllegalArgumentException) {
                throw MalformedDataException("invalid kdf parameters", e)
            }
            if (params.memoryKiB > MAX_MEMORY_KIB || params.iterations > MAX_ITERATIONS) throw MalformedDataException("kdf cost too high")
            return KdfDescriptor(type, salt, params)
        }

        private const val MAX_MEMORY_KIB = 1024 * 1024
        private const val MAX_ITERATIONS = 64
    }
}

/** Credential the user presents to create or restore a backup. */
sealed interface BackupCredential {
    class Recovery(val key: RecoveryKey) : BackupCredential

    /** 32-byte WebAuthn PRF extension output for the backup passkey. */
    class PasskeyPrf(val output: ByteArray) : BackupCredential
}

/**
 * Phase 056 — backup key hierarchy. master = Argon2id(recovery key, salt) or HKDF(PRF output, salt);
 * subkeys via HKDF: chunk encryption base, chunk-id (dedupe) HMAC key, manifest key, header MAC key.
 */
class BackupKeys private constructor(val descriptor: KdfDescriptor, master: ByteArray) {
    internal val chunkKeyBase: ByteArray
    internal val chunkIdKey: ByteArray
    internal val manifestKey: ByteArray
    internal val headerMacKey: ByteArray

    init {
        val parts = Hkdf.deriveSplit(master, descriptor.salt, "Aether_Backup_Subkeys_v1", 32, 32, 32, 32)
        chunkKeyBase = parts[0]
        chunkIdKey = parts[1]
        manifestKey = parts[2]
        headerMacKey = parts[3]
        wipeAll(master)
    }

    fun destroy() = wipeAll(chunkKeyBase, chunkIdKey, manifestKey, headerMacKey)

    override fun toString() = "BackupKeys(${descriptor.type}, [REDACTED])"

    companion object {
        /** New backup setup with a fresh salt (salt then stays fixed so incremental chunks dedupe). */
        fun newDescriptor(
            type: KdfDescriptor.Type,
            params: Argon2Params = Argon2Params.BACKUP,
            random: SecureRandom = CryptoRandom.secure,
        ) = KdfDescriptor(type, CryptoRandom.bytes(KdfDescriptor.SALT_BYTES, random), params)

        fun derive(credential: BackupCredential, descriptor: KdfDescriptor): BackupKeys = when (credential) {
            is BackupCredential.Recovery -> {
                if (descriptor.type != KdfDescriptor.Type.RECOVERY_KEY_ARGON2ID) throw InvalidKeyException("backup uses a passkey")
                val input = credential.key.canonicalBytes()
                val master = Argon2id.derive(input, descriptor.salt, descriptor.params.copy(outputLength = 32))
                wipeAll(input)
                BackupKeys(descriptor, master)
            }
            is BackupCredential.PasskeyPrf -> {
                if (descriptor.type != KdfDescriptor.Type.PASSKEY_PRF) throw InvalidKeyException("backup uses a recovery key")
                if (credential.output.size < 32) throw InvalidKeyException("PRF output must be at least 32 bytes")
                BackupKeys(descriptor, Hkdf.derive(credential.output, descriptor.salt, "Aether_Backup_PRF_v1", 32))
            }
        }
    }
}
