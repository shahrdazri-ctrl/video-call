package com.aether.feature.auth.phone

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aether.core.common.asciiDigits
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.wipe
import com.aether.core.sync.account.PhoneVerification
import com.aether.feature.auth.data.AuthRepository
import com.aether.feature.auth.passkey.PasskeyCeremony
import com.aether.feature.auth.sms.SmsCodeExtractor
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AuthStep {
    /** Country + national number. */
    Phone,

    /** 6-digit SMS code (auto-filled through the SMS User Consent API). */
    Code,

    /** The number's account has Two-Step Verification: its 6-digit PIN unlocks re-registration. */
    Pin,

    /** Registered by phone: offer a passkey for passwordless re-authentication (skippable). */
    EnrollPasskey,
}

@Immutable
data class PhoneAuthUiState(
    val step: AuthStep = AuthStep.Phone,
    val countries: ImmutableList<Country> = persistentListOf(),
    val country: Country? = null,
    val number: String = "",
    val e164: String? = null,
    /** [e164] in international display form ("+44 7400 123456"). */
    val internationalNumber: String? = null,
    val code: String = "",
    val pin: String = "",
    val busy: Boolean = false,
    val error: AuthError? = null,
    val resendInSeconds: Int = 0,
    /** A PIN was entered for a locked account; the next code completes re-registration with it. */
    val pinAccepted: Boolean = false,
) {
    val canSubmitNumber: Boolean get() = e164 != null && !busy
}

/** One-shot navigation out of the auth flow. */
enum class AuthExit { ProfileSetup }

/**
 * Phase 082 — phone number and passkey sign-up.
 *
 * Phone: country picker → libphonenumber validation → OTP (SMS User Consent auto-fill) → registered. If the gateway
 * answers 423 `registration_locked`, the account has Two-Step Verification: the code was consumed, so after the PIN
 * is entered the token is derived ([AuthRepository.registrationLockToken]) and a fresh code is requested; the next
 * verify carries the token. After a phone registration the user is offered a passkey for passwordless
 * re-authentication. Passkey: create a passkey-only account, or recover an existing account with one of its passkeys.
 */
@HiltViewModel
class PhoneAuthViewModel @Inject constructor(
    private val repository: AuthRepository,
    private val numbers: PhoneNumbers,
    private val defaultRegion: DefaultRegionSource,
    private val dispatchers: AetherDispatchers,
) : ViewModel() {
    private val _state = MutableStateFlow(PhoneAuthUiState())
    val state: StateFlow<PhoneAuthUiState> = _state.asStateFlow()

    private val exits = Channel<AuthExit>(Channel.BUFFERED)
    val exit: Flow<AuthExit> = exits.receiveAsFlow()

    private var verification: PhoneVerification? = null
    private var lockToken: ByteArray? = null
    private var countdown: Job? = null

    init {
        viewModelScope.launch {
            val (countries, country) = withContext(dispatchers.default) {
                val all = numbers.countries(Locale.getDefault())
                val region = defaultRegion.regionCode()
                all to (all.firstOrNull { it.regionCode == region } ?: all.firstOrNull())
            }
            _state.update { it.copy(countries = countries.toImmutableList(), country = it.country ?: country) }
        }
    }

    fun selectCountry(country: Country) = viewModelScope.launch {
        val current = _state.value.number
        val (formatted, e164) = format(country, current)
        _state.update { it.copy(country = country, number = formatted, e164 = e164, internationalNumber = display(e164), error = null) }
    }

    fun onNumberChanged(input: String) = viewModelScope.launch {
        val country = _state.value.country ?: return@launch
        val (formatted, e164) = format(country, input)
        _state.update { it.copy(number = formatted, e164 = e164, internationalNumber = display(e164), error = null) }
    }

    fun submitNumber() {
        val phone = _state.value.e164
        if (phone == null) {
            _state.update { it.copy(error = AuthError.InvalidNumber) }
            return
        }
        requestCode(phone)
    }

    fun resendCode() {
        val phone = _state.value.e164 ?: return
        if (_state.value.resendInSeconds > 0) return
        requestCode(phone)
    }

    /** Back to the number step ("Wrong number?"); any entered PIN is forgotten. */
    fun editNumber() {
        clearLock()
        verification = null
        countdown?.cancel()
        _state.update { it.copy(step = AuthStep.Phone, code = "", pin = "", pinAccepted = false, error = null, resendInSeconds = 0) }
    }

    fun onCodeChanged(input: String) {
        val code = input.asciiDigits().filter(Char::isDigit).take(SmsCodeExtractor.CODE_LENGTH)
        _state.update { it.copy(code = code, error = null) }
        if (code.length == SmsCodeExtractor.CODE_LENGTH) verifyCode(code)
    }

    fun onPinChanged(input: String) {
        val pin = input.asciiDigits().filter(Char::isDigit).take(PIN_LENGTH)
        _state.update { it.copy(pin = pin, error = null) }
        if (pin.length == PIN_LENGTH) submitPin(pin)
    }

    fun createPasskeyAccount(ceremony: PasskeyCeremony) = passkey { repository.createPasskeyAccount(ceremony) }

    fun recoverWithPasskey(ceremony: PasskeyCeremony) = passkey { repository.recoverWithPasskey(ceremony) }

    fun enrollPasskey(ceremony: PasskeyCeremony) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                repository.enrollPasskey(ceremony)
                exits.send(AuthExit.ProfileSetup)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!AuthErrors.isCancellation(e)) SafeLogger.w(TAG, e) { "passkey enrollment failed" }
                val error = if (AuthErrors.isCancellation(e)) null else AuthErrors.forPasskey(e)
                _state.update { it.copy(error = error) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun skipPasskeyEnrollment() {
        viewModelScope.launch { exits.send(AuthExit.ProfileSetup) }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    override fun onCleared() {
        clearLock()
    }

    private suspend fun format(country: Country, input: String): Pair<String, String?> = withContext(dispatchers.default) {
        numbers.formatAsYouType(country.regionCode, input) to numbers.toE164(country.regionCode, input)
    }

    private suspend fun display(e164: String?): String? = e164?.let { withContext(dispatchers.default) { numbers.formatInternational(it) } }

    private fun requestCode(phone: String) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                verification = repository.requestCode(phone)
                _state.update { it.copy(step = AuthStep.Code, code = "", busy = false) }
                startCountdown()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SafeLogger.w(TAG, e) { "code request failed" }
                _state.update { it.copy(busy = false, error = AuthErrors.forPhone(e, verifying = false)) }
            }
        }
    }

    private fun verifyCode(code: String) {
        val pending = verification ?: return run { _state.update { it.copy(error = AuthError.CodeExpired) } }
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                repository.verifyCode(pending, code, lockToken)
                verification = null
                clearLock()
                countdown?.cancel()
                _state.update { it.copy(busy = false, step = AuthStep.EnrollPasskey, code = "", pin = "", resendInSeconds = 0) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onVerifyFailed(e)
            }
        }
    }

    private fun onVerifyFailed(error: Exception) {
        if (AuthErrors.isRegistrationLocked(error)) {
            // The gateway consumed the code before checking the lock: the PIN step requests a fresh one.
            verification = null
            val wrongPin = lockToken != null
            clearLock()
            countdown?.cancel()
            _state.update {
                it.copy(
                    busy = false,
                    step = AuthStep.Pin,
                    code = "",
                    pin = "",
                    pinAccepted = false,
                    resendInSeconds = 0,
                    error = if (wrongPin) AuthError.WrongPin else null,
                )
            }
            return
        }
        SafeLogger.w(TAG, error) { "code verification failed" }
        val mapped = AuthErrors.forPhone(error, verifying = true)
        if (mapped == AuthError.CodeExpired) {
            verification = null
            countdown?.cancel()
        }
        val expired = mapped == AuthError.CodeExpired
        _state.update { it.copy(busy = false, code = "", error = mapped, resendInSeconds = if (expired) 0 else it.resendInSeconds) }
    }

    private fun submitPin(pin: String) {
        val phone = _state.value.e164 ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val chars = pin.toCharArray()
            try {
                clearLock()
                lockToken = repository.registrationLockToken(chars, phone)
                verification = repository.requestCode(phone)
                _state.update { it.copy(busy = false, step = AuthStep.Code, code = "", pin = "", pinAccepted = true) }
                startCountdown()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SafeLogger.w(TAG, e) { "PIN step failed" }
                clearLock()
                _state.update { it.copy(busy = false, pin = "", error = AuthErrors.forPhone(e, verifying = false)) }
            } finally {
                chars.fill('\u0000')
            }
        }
    }

    private fun passkey(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                block()
                exits.send(AuthExit.ProfileSetup)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!AuthErrors.isCancellation(e)) SafeLogger.w(TAG, e) { "passkey sign-up failed" }
                val error = if (AuthErrors.isCancellation(e)) null else AuthErrors.forPasskey(e)
                _state.update { it.copy(error = error) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun startCountdown() {
        countdown?.cancel()
        countdown = viewModelScope.launch {
            for (left in RESEND_SECONDS downTo 0) {
                _state.update { it.copy(resendInSeconds = left) }
                if (left > 0) delay(SECOND_MILLIS)
            }
        }
    }

    private fun clearLock() {
        lockToken?.wipe()
        lockToken = null
    }

    companion object {
        const val PIN_LENGTH = 6
        const val RESEND_SECONDS = 60
        private const val SECOND_MILLIS = 1_000L
        private const val TAG = "PhoneAuth"
    }
}
