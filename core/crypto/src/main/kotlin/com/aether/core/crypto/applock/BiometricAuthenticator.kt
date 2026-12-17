package com.aether.core.crypto.applock

import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Strings shown in the system prompt (supplied by the UI layer, localized). */
data class PromptText(val title: String, val subtitle: String? = null, val negativeButton: String)

sealed interface BiometricOutcome {
    data class Success(val cryptoObject: BiometricPrompt.CryptoObject?) : BiometricOutcome

    /** User chose the in-app PIN instead (API < 30 negative button). */
    data object UsePin : BiometricOutcome

    data object Cancelled : BiometricOutcome

    data object LockedOut : BiometricOutcome

    data class Error(val code: Int) : BiometricOutcome
}

enum class BiometricAvailability { AVAILABLE, NONE_ENROLLED, NO_HARDWARE, UNAVAILABLE, SECURITY_UPDATE_REQUIRED }

/**
 * Phase 053 — BiometricPrompt helper: Class 3 (BIOMETRIC_STRONG) biometrics with device-credential
 * fallback. API 28–29 cannot combine STRONG with DEVICE_CREDENTIAL in one prompt, so there the prompt is
 * STRONG-only with a negative button that routes to the app PIN.
 */
object BiometricAuthenticator {
    fun allowedAuthenticators(sdkInt: Int = Build.VERSION.SDK_INT): Int =
        if (sdkInt >= Build.VERSION_CODES.R) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_STRONG

    fun availability(context: Context): BiometricAvailability =
        when (BiometricManager.from(context).canAuthenticate(allowedAuthenticators())) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricAvailability.NONE_ENROLLED
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> BiometricAvailability.NO_HARDWARE
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> BiometricAvailability.SECURITY_UPDATE_REQUIRED
            else -> BiometricAvailability.UNAVAILABLE
        }

    fun promptInfo(text: PromptText, sdkInt: Int = Build.VERSION.SDK_INT, withCrypto: Boolean = false): BiometricPrompt.PromptInfo {
        // CryptoObject-bound prompts may not allow DEVICE_CREDENTIAL before API 30, and per-use keys
        // (UserAuthPolicy.PerUseBiometric) only accept strong biometrics.
        val authenticators = if (withCrypto) BIOMETRIC_STRONG else allowedAuthenticators(sdkInt)
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(text.title)
            .setConfirmationRequired(false)
            .setAllowedAuthenticators(authenticators)
        text.subtitle?.let(builder::setSubtitle)
        if (authenticators and DEVICE_CREDENTIAL == 0) builder.setNegativeButtonText(text.negativeButton)
        return builder.build()
    }

    /** Shows the prompt and suspends until it resolves. Must be called on the main thread. */
    suspend fun authenticate(
        activity: FragmentActivity,
        text: PromptText,
        cryptoObject: BiometricPrompt.CryptoObject? = null,
    ): BiometricOutcome = suspendCancellableCoroutine { cont ->
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (cont.isActive) cont.resume(BiometricOutcome.Success(result.cryptoObject))
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (cont.isActive) cont.resume(mapError(errorCode))
                }
            },
        )
        cont.invokeOnCancellation { prompt.cancelAuthentication() }
        val info = promptInfo(text, withCrypto = cryptoObject != null)
        if (cryptoObject != null) prompt.authenticate(info, cryptoObject) else prompt.authenticate(info)
    }

    fun mapError(code: Int): BiometricOutcome = when (code) {
        BiometricPrompt.ERROR_NEGATIVE_BUTTON -> BiometricOutcome.UsePin
        BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_CANCELED -> BiometricOutcome.Cancelled
        BiometricPrompt.ERROR_LOCKOUT, BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> BiometricOutcome.LockedOut
        else -> BiometricOutcome.Error(code)
    }
}
