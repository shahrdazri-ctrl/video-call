package com.aether.feature.settings.backup

import androidx.compose.runtime.Immutable
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.backup.KdfDescriptor
import com.aether.core.crypto.backup.RecoveryKey
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.wipeAll
import com.aether.core.database.prefs.BackupFrequency
import com.aether.core.database.prefs.BackupMethod
import com.aether.core.database.prefs.BackupPreferences
import com.aether.core.database.prefs.BackupPreferencesRepository
import com.aether.core.database.prefs.BackupRunStatus
import com.aether.core.database.prefs.BackupVerificationStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

enum class RecoverySetupStep { Reveal, Confirm }

/** Recovery-key setup in progress. [formattedKey] is shown once on a FLAG_SECURE screen and never persisted in UI state. */
@Immutable
data class RecoverySetupUi(
    val step: RecoverySetupStep,
    val formattedKey: String,
    val savedAcknowledged: Boolean = false,
    val confirmError: Boolean = false,
)

enum class BackupMessage {
    Enabled,
    Disabled,
    Queued,
    PasskeyCancelled,
    PasskeyUnsupported,
    PasskeyFailed,
    KeyMatches,
    KeyMismatch,
    Copied,
}

@Immutable
data class BackupUiState(
    val loaded: Boolean = false,
    val method: BackupMethod = BackupMethod.None,
    val wifiOnly: Boolean = true,
    val requireCharging: Boolean = true,
    val frequency: BackupFrequency = BackupFrequency.Daily,
    val lastBackupAtMillis: Long? = null,
    val lastUploadedBytes: Long = 0,
    val lastReusedChunks: Int = 0,
    val lastRunStatus: BackupRunStatus = BackupRunStatus.Never,
    val lastVerifiedAtMillis: Long? = null,
    val lastVerification: BackupVerificationStatus = BackupVerificationStatus.Never,
    val activity: BackupActivity = BackupActivity.Idle,
    val recoverySetup: RecoverySetupUi? = null,
    val pendingPasskeyRequestJson: String? = null,
    val message: BackupMessage? = null,
) {
    val enabled: Boolean get() = method != BackupMethod.None
}

private data class BackupLocalState(
    val recoverySetup: RecoverySetupUi? = null,
    val pendingPasskeyRequestJson: String? = null,
    val message: BackupMessage? = null,
)

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val coordinator: BackupCoordinator,
    private val preferences: BackupPreferencesRepository,
    private val relyingParty: BackupRelyingParty,
    private val dispatchers: AetherDispatchers,
    val prfClient: PasskeyPrfClient,
) : ViewModel() {
    private val local = MutableStateFlow(BackupLocalState())
    private var pendingKey: RecoveryKey? = null
    private var pendingDescriptor: KdfDescriptor? = null

    val state: StateFlow<BackupUiState> = combine(preferences.preferences, coordinator.activity, local) { prefs, activity, local ->
        prefs.toUiState(activity, local)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), BackupUiState())

    fun startRecoverySetup() {
        viewModelScope.launch {
            val key = withContext(dispatchers.default) { RecoveryKey.generate() }
            replacePendingKey(key)
            local.update { it.copy(recoverySetup = RecoverySetupUi(RecoverySetupStep.Reveal, key.formatted())) }
        }
    }

    fun acknowledgeSaved(saved: Boolean) = updateSetup { it.copy(savedAcknowledged = saved) }

    fun proceedToConfirm() = updateSetup { if (it.savedAcknowledged) it.copy(step = RecoverySetupStep.Confirm) else it }

    fun backToReveal() = updateSetup { it.copy(step = RecoverySetupStep.Reveal, confirmError = false) }

    fun onKeyCopied() = local.update { it.copy(message = BackupMessage.Copied) }

    /** The user re-types the key; only an exact (constant-time) match enables backups. */
    fun confirmRecoveryKey(input: String) {
        val key = pendingKey ?: return
        val typed = try {
            RecoveryKey.parse(input)
        } catch (expected: MalformedDataException) {
            null
        }
        val matches = typed != null && typed == key
        typed?.destroy()
        if (!matches) {
            updateSetup { it.copy(confirmError = true) }
            return
        }
        viewModelScope.launch {
            coordinator.enableWithRecoveryKey(key)
            replacePendingKey(null)
            local.update { it.copy(recoverySetup = null, message = BackupMessage.Enabled) }
        }
    }

    fun cancelRecoverySetup() {
        replacePendingKey(null)
        local.update { it.copy(recoverySetup = null) }
    }

    /** Builds a PRF assertion request bound to a fresh backup salt; the route runs the passkey sheet. */
    fun startPasskeySetup() {
        val descriptor = coordinator.newDescriptor(KdfDescriptor.Type.PASSKEY_PRF)
        pendingDescriptor = descriptor
        val json = PasskeyPrfJson.requestJson(
            rpId = relyingParty.rpId,
            challenge = CryptoRandom.bytes(CHALLENGE_BYTES),
            prfInput = PasskeyPrfJson.prfInput(descriptor),
            allowCredentialId = null,
        )
        local.update { it.copy(pendingPasskeyRequestJson = json) }
    }

    fun onPasskeyResult(result: Result<String>) {
        local.update { it.copy(pendingPasskeyRequestJson = null) }
        val descriptor = pendingDescriptor ?: return
        pendingDescriptor = null
        viewModelScope.launch {
            val message = result.fold(
                onSuccess = { json -> enablePasskey(descriptor, json) },
                onFailure = { error ->
                    when (error) {
                        is GetCredentialCancellationException -> BackupMessage.PasskeyCancelled
                        is GetCredentialException -> BackupMessage.PasskeyFailed
                        else -> throw error
                    }
                },
            )
            local.update { it.copy(message = message) }
        }
    }

    private suspend fun enablePasskey(descriptor: KdfDescriptor, responseJson: String): BackupMessage {
        val assertion = try {
            PasskeyPrfJson.parseAssertion(responseJson)
        } catch (expected: PrfUnsupportedException) {
            return BackupMessage.PasskeyUnsupported
        } catch (expected: SerializationException) {
            return BackupMessage.PasskeyFailed
        }
        return try {
            coordinator.enableWithPasskey(descriptor, assertion)
            BackupMessage.Enabled
        } finally {
            wipeAll(assertion.output)
        }
    }

    fun backUpNow() {
        coordinator.backUpNow()
        local.update { it.copy(message = BackupMessage.Queued) }
    }

    fun verify() {
        viewModelScope.launch { coordinator.verify() }
    }

    fun checkRecoveryKey(input: String) {
        viewModelScope.launch {
            val matches = coordinator.matchesStoredRecoveryKey(input)
            local.update { it.copy(message = if (matches) BackupMessage.KeyMatches else BackupMessage.KeyMismatch) }
        }
    }

    fun setWifiOnly(enabled: Boolean) = updatePrefs { preferences.setWifiOnly(enabled) }

    fun setRequireCharging(enabled: Boolean) = updatePrefs { preferences.setRequireCharging(enabled) }

    fun setFrequency(frequency: BackupFrequency) = updatePrefs { preferences.setFrequency(frequency) }

    fun disable() {
        viewModelScope.launch {
            coordinator.disable()
            local.update { it.copy(message = BackupMessage.Disabled) }
        }
    }

    fun dismissMessage() = local.update { it.copy(message = null) }

    override fun onCleared() {
        replacePendingKey(null)
    }

    private fun updatePrefs(write: suspend () -> Unit) {
        viewModelScope.launch {
            write()
            coordinator.reschedule()
        }
    }

    private fun updateSetup(transform: (RecoverySetupUi) -> RecoverySetupUi) =
        local.update { state -> state.copy(recoverySetup = state.recoverySetup?.let(transform)) }

    private fun replacePendingKey(key: RecoveryKey?) {
        pendingKey?.takeIf { it !== key }?.destroy()
        pendingKey = key
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val CHALLENGE_BYTES = 32
    }
}

private fun BackupPreferences.toUiState(activity: BackupActivity, local: BackupLocalState) = BackupUiState(
    loaded = true,
    method = method,
    wifiOnly = wifiOnly,
    requireCharging = requireCharging,
    frequency = frequency,
    lastBackupAtMillis = lastBackupAtMillis,
    lastUploadedBytes = lastUploadedBytes,
    lastReusedChunks = lastReusedChunks,
    lastRunStatus = lastRunStatus,
    lastVerifiedAtMillis = lastVerifiedAtMillis,
    lastVerification = lastVerification,
    activity = activity,
    recoverySetup = local.recoverySetup,
    pendingPasskeyRequestJson = local.pendingPasskeyRequestJson,
    message = local.message,
)
