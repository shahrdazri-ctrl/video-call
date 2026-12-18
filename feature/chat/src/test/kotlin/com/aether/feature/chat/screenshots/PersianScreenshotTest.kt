package com.aether.feature.chat.screenshots

import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.aether.core.designsystem.icon.MessageTickStatus
import com.aether.core.designsystem.theme.AetherPalette
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.chat.model.AttachmentUi
import com.aether.feature.chat.model.MessageKind
import com.aether.feature.chat.model.ReactionPillUi
import com.aether.feature.chat.model.TimelineItem
import com.aether.feature.chat.testing.ConversationUnderTest
import com.aether.feature.chat.testing.RecordingCommands
import com.aether.feature.chat.testing.baseState
import com.aether.feature.chat.testing.item
import com.aether.feature.chat.testing.message
import com.aether.feature.chat.testing.sampleHeader
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.collections.immutable.persistentListOf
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

    private fun voiceNote() = message(8, kind = MessageKind.VOICE_NOTE, body = null).copy(
        attachments = persistentListOf(
            AttachmentUi(
                id = "voice",
                mimeType = "audio/ogg",
                fileName = null,
                sizeBytes = 32_000,
                aspectRatio = 1f,
                durationMs = 14_000,
                thumbHash = null,
                localPath = null,
                waveform = persistentListOf(
                    .1f, .2f, .3f, .8f, .6f, .9f, .2f, .4f, .5f, .1f, .2f, .4f, .7f, .9f, .3f, .4f,
                    .6f, .3f, .2f, .1f, .2f, .5f, .4f, .8f, .6f, .7f, .9f, .5f, .6f, .3f, .2f, .1f,
                ),
                progress = null,
                isUploaded = true,
                transcription = null,
                pageCount = null,
            ),
        ),
    )

    private fun capture(palette: AetherPalette, mode: String) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            AetherTheme(palette = palette) {
                val rows = remember {
                    listOf(
                        item(message(10, body = "پس می‌بینمت 🌿")),
                        item(message(9, outgoing = true, body = "حتماً، اون لنز رو هم میارم", tick = MessageTickStatus.Read)),
                        item(voiceNote()),
                        item(message(7, outgoing = true, body = "قرارمون ساعت شش، جلوی باغ", tick = MessageTickStatus.Read)),
                        item(message(6, outgoing = true, body = "آره، توی کیفمه", tick = MessageTickStatus.Read)),
                        item(message(5, body = "دوربینت رو هم میاری؟")),
                        item(message(4, body = "چه خوب! نور عصرش رو خیلی دوست دارم.")),
                        item(
                            message(
                                3, outgoing = true, body = "بریم باغ نگارستان؟",
                                reactions = persistentListOf(ReactionPillUi("❤️", 1, false, false)),
                            ),
                        ),
                        item(message(2, outgoing = true, body = "آره، از پنج به بعد آزادم")),
                        item(message(1, body = "سلام، امروز برای عکاسی وقت داری؟")),
                        TimelineItem.DayDivider(20_574),
                    )
                }
                ConversationUnderTest(
                    baseState.copy(header = sampleHeader.copy(title = "سارا امیری")), rows, RecordingCommands(), palette = palette,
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
            "build/persian/chat-$mode.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
        )
    }
}
