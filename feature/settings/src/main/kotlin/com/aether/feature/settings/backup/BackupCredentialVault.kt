package com.aether.feature.settings.backup

import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.backup.BackupCredential
import com.aether.core.crypto.backup.KdfDescriptor
import com.aether.core.crypto.backup.RecoveryKey
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.core.crypto.primitives.wipeAll
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter

/** Credential plus the fixed KDF descriptor (salt) of the current backup chain. Call [destroy] after use. */
class StoredBackupCredential(val descriptor: KdfDescriptor, val credential: BackupCredential) {
    fun destroy() {
        when (credential) {
            is BackupCredential.Recovery -> credential.key.destroy()
            is BackupCredential.PasskeyPrf -> wipeAll(credential.output)
        }
    }

    override fun toString() = "StoredBackupCredential(${descriptor.type}, [REDACTED])"
}

/**
 * Keeps the backup credential in the hardware-sealed crypto blob store so scheduled backups can run unattended.
 * Format: `version | descriptor | secret` where secret is the canonical recovery key or the 32-byte PRF output.
 */
class BackupCredentialVault(private val store: SecureBlobStore) {
    suspend fun save(descriptor: KdfDescriptor, credential: BackupCredential) {
        val secret = when (credential) {
            is BackupCredential.Recovery -> credential.key.canonicalBytes()
            is BackupCredential.PasskeyPrf -> credential.output.copyOf()
        }
        val encoded = ByteWriter().byte(VERSION).bytes(descriptor.serialize()).bytes(secret).toByteArray()
        try {
            store.write(NAME, encoded)
        } finally {
            wipeAll(secret, encoded)
        }
    }

    /** `null` when backups were never set up (or the record is unreadable, which disables backups safely). */
    suspend fun load(): StoredBackupCredential? {
        val bytes = store.read(NAME) ?: return null
        return try {
            decode(bytes)
        } catch (expected: MalformedDataException) {
            null
        } finally {
            wipeAll(bytes)
        }
    }

    suspend fun clear() = store.delete(NAME)

    private fun decode(bytes: ByteArray): StoredBackupCredential {
        val reader = ByteReader(bytes)
        if (reader.byte() != VERSION) throw MalformedDataException("unknown backup credential version")
        val descriptor = KdfDescriptor.read(ByteReader(reader.bytes()))
        val secret = reader.bytes()
        reader.expectEnd()
        val credential = when (descriptor.type) {
            KdfDescriptor.Type.RECOVERY_KEY_ARGON2ID -> try {
                BackupCredential.Recovery(RecoveryKey.parse(String(secret, Charsets.US_ASCII)))
            } finally {
                wipeAll(secret)
            }
            KdfDescriptor.Type.PASSKEY_PRF -> BackupCredential.PasskeyPrf(secret)
        }
        return StoredBackupCredential(descriptor, credential)
    }

    private companion object {
        const val NAME = "settings.backup.credential.v1"
        const val VERSION = 1
    }
}
