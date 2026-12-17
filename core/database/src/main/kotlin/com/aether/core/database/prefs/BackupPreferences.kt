package com.aether.core.database.prefs

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

/** How the backup master key is protected. Secrets themselves never live here, only in the hardware-sealed store. */
@Serializable
enum class BackupMethod { None, RecoveryKey, Passkey }

@Serializable
enum class BackupFrequency(val days: Long) {
    Daily(1),
    Weekly(7),
}

@Serializable
enum class BackupRunStatus { Never, Succeeded, Failed }

@Serializable
enum class BackupVerificationStatus { Never, Healthy, Corrupt, WrongKey, Unreachable }

/** Encrypted-backup schedule and health, read by the settings UI, the backup worker and chat-list banners (Phase 174). */
@Serializable
data class BackupPreferences(
    val method: BackupMethod = BackupMethod.None,
    /** Only run on unmetered networks (Wi-Fi / Ethernet). */
    val wifiOnly: Boolean = true,
    /** Only run while charging. */
    val requireCharging: Boolean = true,
    val frequency: BackupFrequency = BackupFrequency.Daily,
    /** Monotonic backup sequence of the last successful run (incremental: unchanged chunks are reused). */
    val lastSequence: Long = 0,
    val lastBackupAtMillis: Long? = null,
    val lastBackupIdHex: String? = null,
    val lastUploadedBytes: Long = 0,
    val lastReusedChunks: Int = 0,
    val lastRunStatus: BackupRunStatus = BackupRunStatus.Never,
    val lastVerifiedAtMillis: Long? = null,
    val lastVerification: BackupVerificationStatus = BackupVerificationStatus.Never,
    /** WebAuthn credential id (base64url) of the passkey whose PRF output protects the backup. */
    val passkeyCredentialId: String? = null,
) {
    val enabled: Boolean get() = method != BackupMethod.None

    fun sanitized(): BackupPreferences = copy(
        lastSequence = lastSequence.coerceAtLeast(0),
        lastUploadedBytes = lastUploadedBytes.coerceAtLeast(0),
        lastReusedChunks = lastReusedChunks.coerceAtLeast(0),
        passkeyCredentialId = passkeyCredentialId.takeIf { method == BackupMethod.Passkey },
    )
}

class BackupPreferencesRepository(private val store: JsonPreferencesStore<BackupPreferences>) {
    val preferences: Flow<BackupPreferences> = store.data

    val enabled: Flow<Boolean> = preferences.map { it.enabled }.distinctUntilChanged()

    suspend fun enable(method: BackupMethod, passkeyCredentialId: String? = null) = store.update {
        BackupPreferences(
            method = method,
            wifiOnly = it.wifiOnly,
            requireCharging = it.requireCharging,
            frequency = it.frequency,
            passkeyCredentialId = passkeyCredentialId,
        )
    }

    /** Turns backups off and forgets the history of the previous key. */
    suspend fun disable() = store.update {
        BackupPreferences(wifiOnly = it.wifiOnly, requireCharging = it.requireCharging, frequency = it.frequency)
    }

    suspend fun setWifiOnly(enabled: Boolean) = store.update { it.copy(wifiOnly = enabled) }

    suspend fun setRequireCharging(enabled: Boolean) = store.update { it.copy(requireCharging = enabled) }

    suspend fun setFrequency(frequency: BackupFrequency) = store.update { it.copy(frequency = frequency) }

    suspend fun recordSuccess(
        sequence: Long,
        atMillis: Long,
        backupIdHex: String,
        uploadedBytes: Long,
        reusedChunks: Int,
    ) = store.update {
        it.copy(
            lastSequence = sequence,
            lastBackupAtMillis = atMillis,
            lastBackupIdHex = backupIdHex,
            lastUploadedBytes = uploadedBytes,
            lastReusedChunks = reusedChunks,
            lastRunStatus = BackupRunStatus.Succeeded,
        )
    }

    suspend fun recordFailure() = store.update { it.copy(lastRunStatus = BackupRunStatus.Failed) }

    suspend fun recordVerification(status: BackupVerificationStatus, atMillis: Long) =
        store.update { it.copy(lastVerification = status, lastVerifiedAtMillis = atMillis) }

    companion object {
        const val FILE_NAME = "aether_backup_preferences.json"
        const val TAG = "BackupPrefs"
        val DEFAULT = BackupPreferences()
        val sanitize: (BackupPreferences) -> BackupPreferences = BackupPreferences::sanitized
    }
}
