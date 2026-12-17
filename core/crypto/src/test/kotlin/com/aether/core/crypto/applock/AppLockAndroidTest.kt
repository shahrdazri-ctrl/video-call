package com.aether.core.crypto.applock

import android.app.Activity
import android.view.WindowManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.aether.core.common.time.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppLockAndroidTest {
    @Test
    fun authenticatorsUseStrongBiometricsWithCredentialFallbackOnApi30Plus() {
        assertEquals(BIOMETRIC_STRONG or DEVICE_CREDENTIAL, BiometricAuthenticator.allowedAuthenticators(30))
        assertEquals(BIOMETRIC_STRONG, BiometricAuthenticator.allowedAuthenticators(29))
        val modern = BiometricAuthenticator.promptInfo(PromptText("Unlock Aether", negativeButton = "Use PIN"), sdkInt = 34)
        assertEquals(BIOMETRIC_STRONG or DEVICE_CREDENTIAL, modern.allowedAuthenticators)
        val legacy = BiometricAuthenticator.promptInfo(PromptText("Unlock Aether", negativeButton = "Use PIN"), sdkInt = 29)
        assertEquals("Use PIN", legacy.negativeButtonText)
        val crypto = BiometricAuthenticator.promptInfo(PromptText("Unlock vault", negativeButton = "Cancel"), withCrypto = true)
        assertEquals(BIOMETRIC_STRONG, crypto.allowedAuthenticators)
    }

    @Test
    fun errorCodesMapToOutcomes() {
        assertEquals(BiometricOutcome.UsePin, BiometricAuthenticator.mapError(BiometricPrompt.ERROR_NEGATIVE_BUTTON))
        assertEquals(BiometricOutcome.Cancelled, BiometricAuthenticator.mapError(BiometricPrompt.ERROR_USER_CANCELED))
        assertEquals(BiometricOutcome.LockedOut, BiometricAuthenticator.mapError(BiometricPrompt.ERROR_LOCKOUT))
        val hw = BiometricPrompt.ERROR_HW_UNAVAILABLE
        assertEquals(BiometricOutcome.Error(hw), BiometricAuthenticator.mapError(hw))
    }

    @Test
    fun recentsPlanUsesApi33ScreenshotSwitchElseFlagSecure() {
        assertEquals(RecentsPlan(useRecentsScreenshotApi = true, requiresFlagSecure = false), RecentsPrivacy.plan(true, 33))
        assertEquals(RecentsPlan(useRecentsScreenshotApi = false, requiresFlagSecure = true), RecentsPrivacy.plan(true, 32))
        assertFalse(RecentsPrivacy.plan(false, 26).requiresFlagSecure)
    }

    @Test
    fun applyOnModernApiDoesNotForceFlagSecureUnlessAnotherReasonExists() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        RecentsPrivacy.apply(activity, hideThumbnail = true)
        assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
        RecentsPrivacy.apply(activity, hideThumbnail = true, otherSecureReasons = true)
        assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }

    @Test
    fun lifecycleObserverDrivesTheEngine() {
        val clock = FakeClock()
        val engine = AppLockEngine(clock, AppLockConfig(enabled = true, timeout = AutoLockTimeout.IMMEDIATE))
        engine.onAuthenticated()
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.addObserver(AppLockLifecycleObserver(engine))
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        assertEquals(AppLockState.Unlocked, engine.state.value)
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        assertEquals(AppLockState.Locked, engine.state.value)
    }
}
