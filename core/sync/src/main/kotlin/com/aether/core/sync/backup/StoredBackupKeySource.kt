package com.aether.core.sync.backup

import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.common.wipe
import com.aether.core.crypto.backup.BackupCredential
import com.aether.core.crypto.backup.BackupKeys
import com.aether.core.crypto.backup.BackupResult
import com.aether.core.crypto.backup.KdfDescriptor
import com.aether.core.crypto.backup.RecoveryKey
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the backup settings screen shows. */
data class BackupSettings(
    val enabled: Boolean,
    val credential: KdfDescriptor.Type?,
    val lastSequence: Long,
    val lastCompletedAtMillis: Long?,
)

/**
 * [BackupKeySource] backed by the hardware-sealed crypto blob store. Backups stay off until the user enables them
 * with a recovery key ([enableWithRecoveryKey]) or a passkey PRF output ([enableWithPasskeyPrf]); the credential and
 * the KDF descriptor (fixed salt, so incremental chunks deduplicate) are kept sealed on the device so the daily
 * worker can derive the keys without prompting. [disable] erases both. Sequence numbers increase strictly across
 * completed backups.
 */
class StoredBackupKeySource(
    private val blobs: SecureBlobStore,
    private val clock: Clock,
) : BackupKeySource {
    private val mutex = Mutex()
    private val _settings = MutableStateFlow(
        BackupSettings(enabled = false, credential = null, lastSequence = 0, lastCompletedAtMillis = null),
    )

    /** Last known settings; refreshed by [refresh] and every mutation. */
    val settings: StateFlow<BackupSettings> = _settings.asStateFlow()

    suspend fun refresh(): BackupSettings = mutex.withLock { readSettings().also { _settings.value = it } }

    suspend fun enableWithRecoveryKey(key: RecoveryKey) = enable(
        BackupKeys.newDescriptor(KdfDescriptor.Type.RECOVERY_KEY_ARGON2ID),
        key.canonicalBytes(),
    )

    suspend fun enableWithPasskeyPrf(prfOutput: ByteArray) {
        require(prfOutput.size >= PRF_BYTES) { "PRF output must be at least $PRF_BYTES bytes" }
        enable(BackupKeys.newDescriptor(KdfDescriptor.Type.PASSKEY_PRF), prfOutput.copyOf())
    }

    suspend fun disable() = mutex.withLock {
        blobs.delete(CONFIG)
        _settings.value = readSettings()
    }

    override suspend fun keys(): BackupKeys? = mutex.withLock {
        val sealed = blobs.read(CONFIG) ?: return@withLock null
        val reader = ByteReader(sealed)
        if (reader.byte() != VERSION) {
            SafeLogger.w(TAG) { "unknown backup configuration version; backups paused" }
            return@withLock null
        }
        val descriptor = KdfDescriptor.read(reader)
        val secret = reader.bytes(MAX_SECRET)
        try {
            val credential = when (descriptor.type) {
                KdfDescriptor.Type.RECOVERY_KEY_ARGON2ID -> BackupCredential.Recovery(RecoveryKey.parse(String(secret, Charsets.US_ASCII)))
                KdfDescriptor.Type.PASSKEY_PRF -> BackupCredential.PasskeyPrf(secret.copyOf())
            }
            BackupKeys.derive(credential, descriptor).also {
                if (credential is BackupCredential.Recovery) credential.key.destroy()
                if (credential is BackupCredential.PasskeyPrf) credential.output.wipe()
            }
        } finally {
            secret.wipe()
            sealed.wipe()
        }
    }

    override suspend fun nextSequence(): Long = mutex.withLock { readProgress().first + 1 }

    override suspend fun onBackupCompleted(result: BackupResult) = mutex.withLock {
        val (last, _) = readProgress()
        blobs.write(PROGRESS, ByteWriter().byte(VERSION).long(maxOf(last, result.sequence)).long(clock.nowMillis()).toByteArray())
        _settings.value = readSettings()
    }

    private suspend fun enable(descriptor: KdfDescriptor, secret: ByteArray) = mutex.withLock {
        try {
            blobs.write(CONFIG, ByteWriter().byte(VERSION).raw(descriptor.serialize()).bytes(secret).toByteArray())
        } finally {
            secret.wipe()
        }
        _settings.value = readSettings()
    }

    private suspend fun readProgress(): Pair<Long, Long?> {
        val bytes = blobs.read(PROGRESS) ?: return 0L to null
        val reader = ByteReader(bytes)
        if (reader.byte() != VERSION) return 0L to null
        return reader.long() to reader.long()
    }

    private suspend fun readSettings(): BackupSettings {
        val config = blobs.read(CONFIG)
        val type = config?.let {
            val reader = ByteReader(it)
            if (reader.byte() == VERSION) KdfDescriptor.read(reader).type else null
        }
        config?.wipe()
        val (sequence, at) = readProgress()
        return BackupSettings(enabled = type != null, credential = type, lastSequence = sequence, lastCompletedAtMillis = at)
    }

    private companion object {
        const val TAG = "BackupKeySource"
        const val CONFIG = "backup.config.v1"
        const val PROGRESS = "backup.progress.v1"
        const val VERSION = 1
        const val PRF_BYTES = 32
        const val MAX_SECRET = 256
    }
}
