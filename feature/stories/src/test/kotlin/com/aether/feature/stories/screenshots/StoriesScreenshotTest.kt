package com.aether.feature.stories.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import com.aether.feature.stories.hub.StoriesHubScreen
import com.aether.feature.stories.testing.StoriesVariant
import com.aether.feature.stories.testing.StorySamples
import com.aether.feature.stories.testing.captureVariant
import com.aether.feature.stories.viewer.StoryViewerActions
import com.aether.feature.stories.viewer.StoryViewerScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Screens covered by the `:feature:stories` goldens. */
enum class StoriesScenario {
    Hub,
    ViewerText,
    ViewerReplying,
    ViewerPendingMedia,
    ViewerOwnViewers,
}

/**
 * Golden screenshots of the stories feature (light, dark, right-to-left, 200 % font). Record with
 * `./gradlew :feature:stories:recordRoborazziDebug`, verify with `:feature:stories:verifyRoborazziDebug`.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class StoriesScreenshotTest(private val scenario: StoriesScenario, private val variant: StoriesVariant) {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun snapshot() {
        rule.captureVariant(variant, "src/test/snapshots/stories/${variant.name}/${scenario.name}.png") { Scenario(scenario) }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}_{1}")
        fun parameters(): List<Array<Any>> =
            StoriesScenario.entries.flatMap { scenario -> StoriesVariant.entries.map { arrayOf(scenario, it) } }
    }
}

@Composable
private fun Scenario(scenario: StoriesScenario) {
    when (scenario) {
        StoriesScenario.Hub -> StoriesHubScreen(StorySamples.hub(), onOpen = {}, onCreate = {}, onBack = {})
        StoriesScenario.ViewerText -> StoryViewerScreen(StorySamples.viewer(index = 1), StoryViewerActions())
        StoriesScenario.ViewerReplying -> StoryViewerScreen(StorySamples.viewer().copy(replying = true), StoryViewerActions())
        StoriesScenario.ViewerPendingMedia -> StoryViewerScreen(StorySamples.viewer(index = 2), StoryViewerActions())
        StoriesScenario.ViewerOwnViewers -> StoryViewerScreen(StorySamples.ownWithViewers(), StoryViewerActions())
    }
}
