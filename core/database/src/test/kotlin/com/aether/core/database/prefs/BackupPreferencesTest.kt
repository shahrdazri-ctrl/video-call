package com.aether.core.database.prefs

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class BackupPreferencesTest {
    @TempDir
    lateinit var dir: File

    private fun repo(scope: CoroutineScope) = BackupPreferencesRepository(
        JsonPreferencesStore.create(
            file = { File(dir, "b.json") },
            serializer = BackupPreferences.serializer(),
            defaultValue = BackupPreferencesRepository.DEFAULT,
            scope = scope,
            tag = "t",
            sanitize = BackupPreferencesRepository.sanitize,
        ),
    )

    @Test
    fun `enabling keeps schedule but resets history`() = runTest {
        val repo = repo(backgroundScope)
        repo.setWifiOnly(false)
        repo.setFrequency(BackupFrequency.Weekly)
        repo.enable(BackupMethod.RecoveryKey)
        repo.recordSuccess(sequence = 3, atMillis = 10, backupIdHex = "ab", uploadedBytes = 99, reusedChunks = 2)
        repo.enable(BackupMethod.Passkey, passkeyCredentialId = "cred")
        val prefs = repo.preferences.first()
        assertTrue(prefs.enabled)
        assertFalse(prefs.wifiOnly)
        assertEquals(BackupFrequency.Weekly, prefs.frequency)
        assertEquals(0, prefs.lastSequence)
        assertEquals("cred", prefs.passkeyCredentialId)
        assertEquals(BackupRunStatus.Never, prefs.lastRunStatus)
    }

    @Test
    fun `disable clears method and credential id`() = runTest {
        val repo = repo(backgroundScope)
        repo.enable(BackupMethod.Passkey, passkeyCredentialId = "cred")
        repo.recordVerification(BackupVerificationStatus.Healthy, atMillis = 5)
        repo.disable()
        val prefs = repo.preferences.first()
        assertFalse(prefs.enabled)
        assertNull(prefs.passkeyCredentialId)
        assertEquals(BackupVerificationStatus.Never, prefs.lastVerification)
    }

    @Test
    fun `credential id only survives with the passkey method`() {
        val prefs = BackupPreferences(method = BackupMethod.RecoveryKey, passkeyCredentialId = "x", lastSequence = -4).sanitized()
        assertNull(prefs.passkeyCredentialId)
        assertEquals(0, prefs.lastSequence)
    }
}
