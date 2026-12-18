package com.aether.feature.calls.screenshots

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.aether.core.designsystem.theme.AetherPalette
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.calls.active.ActiveCallActions
import com.aether.feature.calls.active.ActiveCallScreen
import com.aether.feature.calls.active.CallScreenUiModel
import com.aether.feature.calls.active.CallStage
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "fa-rIR-ldrtl-w411dp-h891dp-xhdpi")
class PersianScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun light() = capture(AetherPalette.PorcelainStudio, "light")

    @Test
    fun dark() = capture(AetherPalette.ObsidianVelvet, "dark")

    private fun capture(palette: AetherPalette, mode: String) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            AetherTheme(palette = palette) {
                ActiveCallScreen(
                    CallScreenUiModel("1", "02", "سارا امیری", CallStage.LIVE, elapsed = "۰۴:۱۲", secondOfMinute = 12),
                    ActiveCallActions(),
                )
            }
        }
        rule.mainClock.advanceTimeBy(2200)
        repeat(8) {
            Thread.sleep(40)
            rule.mainClock.advanceTimeByFrame()
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(
            "build/persian/calls-$mode.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
        )
    }
}
