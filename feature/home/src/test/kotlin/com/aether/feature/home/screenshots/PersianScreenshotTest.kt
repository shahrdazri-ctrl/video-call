package com.aether.feature.home.screenshots

import android.graphics.BitmapFactory
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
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
import java.io.File
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoilApi::class)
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
        val preview = AsyncImagePreviewHandler { request ->
            val name = File(request.data.toString()).name
            val stream = requireNotNull(javaClass.getResourceAsStream("/$name"))
            stream.use { requireNotNull(BitmapFactory.decodeStream(it)).asImage() }
        }
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true, LocalAsyncImagePreviewHandler provides preview) {
                AetherTheme(palette = palette) {
                    val names = listOf("سارا", "آرمان", "باران", "امین")
                    val images = listOf("/portrait.jpg", "/face-01.jpg", "/face-02.jpg", "/face-03.jpg", "/face-04.jpg")
                    val friends = names.mapIndexed { index, name ->
                        val avatar = AvatarUiModel(name, name, imageUrl = images[index], story = StoryRingState.Unseen)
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
                        ),
                        totalUnread = 7,
                        archivedCount = 0,
                    )
                    val inbox = state.copy(
                        pinned = state.pinned.mapIndexed { index, row ->
                            val photo = if (index == 0) images[0] else images[4]
                            row.copy(pinned = true, avatar = row.avatar.copy(imageUrl = photo, isOnline = index == 0))
                        }.toImmutableList(),
                        chats = state.chats.mapIndexed { index, row ->
                            row.copy(avatar = row.avatar.copy(imageUrl = images.getOrNull(index + 1)))
                        }.toImmutableList(),
                    )
                    HomeScreen(inbox, HomeSamples.actions())
                }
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
