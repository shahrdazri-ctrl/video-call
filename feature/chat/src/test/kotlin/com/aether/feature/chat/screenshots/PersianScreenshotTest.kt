package com.aether.feature.chat.screenshots

import android.graphics.BitmapFactory
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import com.aether.core.designsystem.icon.MessageTickStatus
import com.aether.core.designsystem.theme.AetherPalette
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.chat.model.AttachmentUi
import com.aether.feature.chat.model.MessageKind
import com.aether.feature.chat.model.ReactionPillUi
import com.aether.feature.chat.model.ReplyPreviewUi
import com.aether.feature.chat.model.TimelineItem
import com.aether.feature.chat.testing.BASE_MILLIS
import com.aether.feature.chat.testing.ConversationUnderTest
import com.aether.feature.chat.testing.RecordingCommands
import com.aether.feature.chat.testing.baseState
import com.aether.feature.chat.testing.item
import com.aether.feature.chat.testing.message
import com.aether.feature.chat.testing.sampleHeader
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlinx.collections.immutable.persistentListOf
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

    private fun voiceNote() = message(8, atMillis = BASE_MILLIS + 300_000L, kind = MessageKind.VOICE_NOTE, body = null).copy(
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
                val preview = remember {
                    AsyncImagePreviewHandler { request ->
                        val fileName = File(request.data.toString()).name
                        val stream = requireNotNull(javaClass.getResourceAsStream("/$fileName"))
                        stream.use { requireNotNull(BitmapFactory.decodeStream(it)).asImage() }
                    }
                }
                val rows = remember {
                    val photo = message(
                        2, atMillis = BASE_MILLIS + 60_000L, kind = MessageKind.IMAGE, body = "نور عصرِ باغ رو ببین!",
                        reactions = persistentListOf(ReactionPillUi("❤️", 1, true, false)),
                    ).copy(
                        attachments = persistentListOf(
                            voiceNote().attachments.first().copy(
                                id = "photo",
                                mimeType = "image/jpeg",
                                fileName = "باغ",
                                localPath = File("src/test/resources/garden.jpg").absolutePath,
                                aspectRatio = 1.65f,
                                waveform = persistentListOf(),
                            ),
                        ),
                    )
                    listOf(
                        item(
                            message(
                                10, atMillis = BASE_MILLIS + 420_000L, outgoing = true,
                                body = "پس تا شش، جلوی باغ 🌿", tick = MessageTickStatus.Read,
                            ),
                        ),
                        item(voiceNote().copy(senderName = "سارا")),
                        item(message(6, atMillis = BASE_MILLIS + 240_000L, body = "ساعت شش خوبه؟").copy(senderName = "سارا")),
                        item(
                            message(
                                4, atMillis = BASE_MILLIS + 180_000L, outgoing = true,
                                body = "من دوربین رو میارم", tick = MessageTickStatus.Read,
                            ),
                        ),
                        item(
                            message(
                                3, atMillis = BASE_MILLIS + 140_000L, outgoing = true,
                                body = "چه نوری! حتماً بریم", tick = MessageTickStatus.Read,
                            ).copy(replyTo = ReplyPreviewUi(photo.id, "alice", false, photo.body.orEmpty(), MessageKind.IMAGE)),
                        ),
                        item(photo.copy(senderName = "سارا")),
                        item(message(1, body = "عصر بریم نگارستان؟").copy(senderName = "سارا")),
                        TimelineItem.DayDivider(20_574),
                    )
                }
                CompositionLocalProvider(LocalInspectionMode provides true, LocalAsyncImagePreviewHandler provides preview) {
                    ConversationUnderTest(
                        baseState.copy(
                            header = sampleHeader.copy(
                                title = "سارا امیری",
                                avatarPath = File("src/test/resources/portrait.jpg").absolutePath,
                            ),
                        ),
                        rows, RecordingCommands(), palette = palette,
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(2200)
        repeat(20) {
            Thread.sleep(40)
            rule.mainClock.advanceTimeByFrame()
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(
            "build/persian/chat-$mode.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
        )
        if (mode == "dark" && System.getenv("AETHER_RECORD_GESTURES") == "1") captureGestures()
    }

    /** Optional clip recorded from actual Compose frames. Run with AETHER_RECORD_GESTURES=1. */
    private fun captureGestures() {
        val target = rule.onNodeWithText("ساعت شش خوبه؟")
        var index = 0
        fun frame() {
            rule.mainClock.advanceTimeBy(48)
            rule.onRoot().captureRoboImage(
                "build/gestures/frame-${(index++).toString().padStart(3, '0')}.png",
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
            )
        }
        frame()
        target.performTouchInput { doubleClick(center) }
        repeat(15) { frame() }
        val row = rule.onNodeWithTag("message-${message(6).id}")
        row.performTouchInput { down(centerRight - Offset(100f, 0f)) }
        repeat(3) { frame() }
        repeat(6) {
            row.performTouchInput { moveBy(Offset(-42f, 0f), 48L) }
            frame()
        }
        row.performTouchInput { up() }
        repeat(10) { frame() }
    }
}
