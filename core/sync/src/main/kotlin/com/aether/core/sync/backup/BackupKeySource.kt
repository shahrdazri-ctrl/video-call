package com.aether.core.sync.backup

import com.aether.core.crypto.backup.BackupKeys
import com.aether.core.crypto.backup.BackupResult

/**
 * Supplies the user's backup keys (derived from the recovery key or passkey PRF by the backup feature) and the
 * backup sequence. Bound by the feature that owns backup settings.
 */
interface BackupKeySource {
    /** Keys for the configured backup, or null when backups are disabled (the worker then does nothing). */
    suspend fun keys(): BackupKeys?

    /** Sequence number for the next backup (strictly increasing). */
    suspend fun nextSequence(): Long

    suspend fun onBackupCompleted(result: BackupResult)
}
