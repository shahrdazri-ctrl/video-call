package com.aether.feature.auth.screenshots

import androidx.compose.ui.test.junit4.createComposeRule
import com.aether.feature.auth.profile.ProfileSetupScreen
import com.aether.feature.auth.profile.ProfileSetupUiState
import com.aether.feature.auth.testing.ProfileSamples
import com.aether.feature.auth.testing.SnapshotVariant
import com.aether.feature.auth.testing.captureVariant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

enum class ProfileSample(val state: () -> ProfileSetupUiState) {
    Empty({ ProfileSamples.empty }),
    Filled({ ProfileSamples.withAvatar() }),
    UsernameTaken({ ProfileSamples.taken }),
    AvatarStudio({ ProfileSamples.studio() }),
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class ProfileSetupScreenshotTest(private val sample: ProfileSample, private val variant: SnapshotVariant) {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun snapshot() {
        val state = sample.state()
        rule.captureVariant(variant, "src/test/snapshots/${variant.name}/ProfileSetup_${sample.name}.png") {
            ProfileSetupScreen(state, ProfileSamples.actions())
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}_{1}")
        fun parameters(): List<Array<Any>> = ProfileSample.entries.flatMap { s -> SnapshotVariant.entries.map { arrayOf(s, it) } }
    }
}
