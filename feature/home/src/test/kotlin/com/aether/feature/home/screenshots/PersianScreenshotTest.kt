package com.aether.feature.home.screenshots

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.aether.core.designsystem.avatar.AvatarUiModel
import com.aether.core.designsystem.avatar.StoryRingState
import com.aether.core.designsystem.icon.MessageTickStatus
import com.aether.core.designsystem.theme.AetherPalette
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.home.model.ActivityKind
import com.aether.feature.home.model.ChatPreview
import com.aether.feature.home.model.LiveActivity
import com.aether.feature.home.model.PreviewKind
import com.aether.feature.home.model.StoryChipUi
import com.aether.feature.home.testing.HomeSamples
import com.aether.feature.home.ui.HomeScreen
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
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
                val names = listOf("سارا", "آرمان", "باران", "امین")
                val friends = names.mapIndexed { index, name ->
                    val avatar = AvatarUiModel(name, name, story = StoryRingState.Unseen)
                    StoryChipUi(name, name, avatar, isSelf = false, unseen = index + 1)
                }
                val state = HomeSamples.populated.copy(
                    self = AvatarUiModel("self", "من"),
                    stories = friends.toImmutableList(),
                    pinned = persistentListOf(
                        HomeSamples.row(
                            "01", "سارا امیری",
                            time = "۱۸:۴۲", unread = 2, activity = LiveActivity(ActivityKind.Typing, null),
                        ),
                        HomeSamples.row(
                            "02", "خانواده", ChatPreview.Message(PreviewKind.Photo, "کنار دریا", false, "مامان"),
                            time = "۱۸:۱۹",
                        ),
                    ),
                    chats = persistentListOf(
                        HomeSamples.row(
                            "03", "آرمان راد", ChatPreview.Message(PreviewKind.Text, "تا نیم ساعت دیگه می‌رسم", true, null),
                            time = "۱۷:۵۴", tick = MessageTickStatus.Read,
                        ),
                        HomeSamples.row(
                            "04", "باران", ChatPreview.Message(PreviewKind.Voice, null, false, null),
                            time = "۱۷:۳۲", unread = 1,
                        ),
                        HomeSamples.row(
                            "05", "گروه کوهنوردی", ChatPreview.Message(PreviewKind.Text, "صبح جمعه، ساعت شش", false, "امین"),
                            time = "۱۶:۲۳", unread = 4,
                        ),
                        HomeSamples.row("06", "کیان صادقی", time = "دیروز", draft = "اسم کتاب چی بود؟"),
                    ),
                    totalUnread = 7,
                    archivedCount = 0,
                )
                HomeScreen(state, HomeSamples.actions())
            }
        }
        rule.mainClock.advanceTimeBy(2200)
        repeat(8) {
            Thread.sleep(40)
            rule.mainClock.advanceTimeByFrame()
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(
            "build/persian/home-$mode.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
        )
    }
}
