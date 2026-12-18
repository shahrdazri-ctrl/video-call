package com.aether.feature.settings.security

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.wipe
import com.aether.core.sync.account.AccountDeletionOutcome
import com.aether.core.sync.account.AccountManager
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Server-side account deletion plus the local wipe. Bound to [AccountManager.deleteAccount], which on success also
 * erases this installation and relaunches the app at onboarding.
 */
fun interface AccountDeletionGateway {
    /** [registrationLock] is the Two-Step Verification token, or `null` when no PIN was asked for. */
    suspend fun deleteAccount(registrationLock: ByteArray?): AccountDeletionOutcome
}

class ManagedAccountDeletion @Inject constructor(private val accounts: AccountManager) : AccountDeletionGateway {
    override suspend fun deleteAccount(registrationLock: ByteArray?): AccountDeletionOutcome = accounts.deleteAccount(registrationLock)
}

/** Where the two-step confirmation stands. */
enum class DeleteAccountStep {
    /** No dialog. */
    Idle,

    /** Step 1: what will be deleted, and that it cannot be undone. */
    Explain,

    /** Step 2: final confirmation (with the two-step PIN when the account has one). */
    Confirm,

    /** The request is in flight. */
    Deleting,

    /** The server deleted the account; the local wipe relaunches the app. */
    Deleted,
}

@Immutable
sealed interface DeleteAccountError {
    data object Network : DeleteAccountError

    data object PinRequired : DeleteAccountError

    /** The local PIN check failed. */
    data class WrongPin(val attemptsRemaining: Int) : DeleteAccountError

    /** The server rejected the PIN's lock token (no local PIN record to count attempts against). */
    data object PinRejected : DeleteAccountError

    data class PinLocked(val untilMillis: Long) : DeleteAccountError

    data object RateLimited : DeleteAccountError

    data object NotPrimary : DeleteAccountError
}

@Immutable
data class DeleteAccountUiState(
    val step: DeleteAccountStep = DeleteAccountStep.Idle,
    /** Whether step 2 asks for the two-step PIN. */
    val pinRequired: Boolean = false,
    val error: DeleteAccountError? = null,
)

/** The "Delete account" flow of the Security Center: explain → confirm (PIN when set) → delete → wipe. */
@HiltViewModel
class DeleteAccountViewModel @Inject constructor(
    private val gateway: AccountDeletionGateway,
    private val pinManager: TwoStepPinManager,
) : ViewModel() {
    private val _state = MutableStateFlow(DeleteAccountUiState())
    val state: StateFlow<DeleteAccountUiState> = _state.asStateFlow()

    fun start() = _state.update { DeleteAccountUiState(step = DeleteAccountStep.Explain) }

    fun cancel() {
        if (_state.value.step != DeleteAccountStep.Deleting && _state.value.step != DeleteAccountStep.Deleted) {
            _state.value = DeleteAccountUiState()
        }
    }

    fun proceed() {
        viewModelScope.launch {
            val pinEnabled = pinManager.refresh().enabled
            _state.update { it.copy(step = DeleteAccountStep.Confirm, pinRequired = it.pinRequired || pinEnabled, error = null) }
        }
    }

    /** [pin] is required when [DeleteAccountUiState.pinRequired]; it is wiped once used. */
    fun confirm(pin: CharArray?) {
        val current = _state.value
        if (current.step != DeleteAccountStep.Confirm) return
        if (current.pinRequired && (pin == null || !TwoStepPinManager.isValidPin(pin))) {
            pin?.fill(' ')
            _state.update { it.copy(error = DeleteAccountError.PinRequired) }
            return
        }
        _state.update { it.copy(step = DeleteAccountStep.Deleting, error = null) }
        viewModelScope.launch {
            val next = try {
                delete(if (current.pinRequired) pin else null)
            } finally {
                pin?.fill(' ')
            }
            _state.value = next
        }
    }

    private suspend fun delete(pin: CharArray?): DeleteAccountUiState {
        var token: ByteArray? = null
        if (pin != null) {
            when (val proof = pinManager.registrationLockFor(pin)) {
                is RegistrationLockProof.Rejected -> return confirmWith(proof.verification.toError(), pinRequired = true)
                is RegistrationLockProof.Ready -> token = proof.token
            }
        }
        return try {
            when (gateway.deleteAccount(token)) {
                AccountDeletionOutcome.Deleted -> DeleteAccountUiState(step = DeleteAccountStep.Deleted)
                AccountDeletionOutcome.RegistrationLockRequired -> confirmWith(
                    if (pin == null) DeleteAccountError.PinRequired else DeleteAccountError.PinRejected,
                    pinRequired = true,
                )
                AccountDeletionOutcome.RateLimited -> confirmWith(DeleteAccountError.RateLimited)
                AccountDeletionOutcome.NotPrimary -> confirmWith(DeleteAccountError.NotPrimary)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            SafeLogger.w(TAG, e) { "account deletion failed" }
            confirmWith(DeleteAccountError.Network)
        } finally {
            token?.wipe()
        }
    }

    private fun confirmWith(error: DeleteAccountError, pinRequired: Boolean = _state.value.pinRequired) =
        DeleteAccountUiState(step = DeleteAccountStep.Confirm, pinRequired = pinRequired, error = error)

    private fun PinVerification.toError(): DeleteAccountError = when (this) {
        is PinVerification.Wrong -> DeleteAccountError.WrongPin(attemptsRemainingBeforeLockout)
        is PinVerification.LockedOut -> DeleteAccountError.PinLocked(untilMillis)
        PinVerification.Correct, PinVerification.NotEnabled -> DeleteAccountError.PinRequired
    }

    private companion object {
        const val TAG = "DeleteAccount"
    }
}
