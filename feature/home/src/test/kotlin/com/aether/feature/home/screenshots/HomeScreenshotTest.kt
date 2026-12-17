package com.aether.feature.home.screenshots

import androidx.compose.ui.test.junit4.createComposeRule
import com.aether.feature.home.model.HomeUiState
import com.aether.feature.home.testing.HomeSamples
import com.aether.feature.home.testing.SnapshotVariant
import com.aether.feature.home.testing.captureVariant
import com.aether.feature.home.ui.HomeScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

enum class HomeSample(val state: HomeUiState) {
    Populated(HomeSamples.populated),
    Empty(HomeSamples.empty),
    GroupsTab(HomeSamples.groupsTab),
    VaultLocked(HomeSamples.vaultLocked),
    QuickPeek(HomeSamples.peeking),
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class HomeScreenshotTest(private val sample: HomeSample, private val variant: SnapshotVariant) {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun snapshot() = rule.captureVariant(variant, "src/test/snapshots/${variant.name}/Home_${sample.name}.png") {
        HomeScreen(sample.state, HomeSamples.actions())
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}_{1}")
        fun parameters(): List<Array<Any>> = HomeSample.entries.flatMap { s -> SnapshotVariant.entries.map { arrayOf(s, it) } }
    }
}
