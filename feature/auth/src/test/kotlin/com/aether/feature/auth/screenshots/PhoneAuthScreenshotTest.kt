package com.aether.feature.auth.screenshots

import androidx.compose.ui.test.junit4.createComposeRule
import com.aether.feature.auth.phone.PhoneAuthScreen
import com.aether.feature.auth.phone.PhoneAuthUiState
import com.aether.feature.auth.testing.AuthSamples
import com.aether.feature.auth.testing.SnapshotVariant
import com.aether.feature.auth.testing.captureVariant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

enum class PhoneAuthSample(val state: PhoneAuthUiState) {
    PhoneEntry(AuthSamples.phone),
    CodeEntry(AuthSamples.code),
    PinEntry(AuthSamples.pin),
    PasskeyEnrollment(AuthSamples.enroll),
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class PhoneAuthScreenshotTest(private val sample: PhoneAuthSample, private val variant: SnapshotVariant) {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun snapshot() = rule.captureVariant(variant, "src/test/snapshots/${variant.name}/PhoneAuth_${sample.name}.png") {
        PhoneAuthScreen(sample.state, AuthSamples.actions())
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}_{1}")
        fun parameters(): List<Array<Any>> = PhoneAuthSample.entries.flatMap { s -> SnapshotVariant.entries.map { arrayOf(s, it) } }
    }
}
