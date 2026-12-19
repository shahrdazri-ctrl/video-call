package com.aether.feature.chat.conversation

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.designsystem.audio.AetherAudioScrubber
import com.aether.core.designsystem.audio.PlaybackSpeed
import com.aether.core.designsystem.theme.AetherPalette
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.sync.chat.OutgoingContent
import com.aether.feature.chat.conversation.components.SwipeToReply
import com.aether.feature.chat.model.MessageKind
import com.aether.feature.chat.model.ReactionPillUi
import com.aether.feature.chat.model.TimelineItem
import com.aether.feature.chat.testing.BASE_MILLIS
import com.aether.feature.chat.testing.ConversationUnderTest
import com.aether.feature.chat.testing.RecordingCommands
import com.aether.feature.chat.testing.baseState
import com.aether.feature.chat.testing.item
import com.aether.feature.chat.testing.message
import com.aether.feature.chat.testing.samplePoll
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Robolectric Compose tests of the conversation screen (Phases 089–109) against recorded commands. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class ConversationScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val commands = RecordingCommands()
    private val incoming = message(1, body = "Hello there")
    private val own = message(2, outgoing = true, body = "Hi Alice", canEdit = true)
    private val rows: List<TimelineItem> = listOf(item(own), item(incoming), TimelineItem.DayDivider(20_000))

    private fun show(state: ConversationUiState = baseState, timeline: List<TimelineItem> = rows) {
        rule.setContent { ConversationUnderTest(state, timeline, commands) }
        rule.waitForIdle()
    }

    @Test
    fun headerTimelineAndComposerRender() {
        show()
        rule.onNodeWithText("Alice").assertIsDisplayed()
        rule.onNodeWithTag("message-${incoming.id}").assertIsDisplayed()
        rule.onNodeWithTag("message-${own.id}").assertIsDisplayed()
        rule.onNodeWithTag("day-divider").assertExists()
        rule.onNodeWithTag("composer-input").assertIsDisplayed()
    }

    @Test
    fun swipeRightRepliesToTheBubble() {
        show()
        rule.onNodeWithTag("message-${incoming.id}").performTouchInput {
            // Start on the bubble (past the row padding); the reply threshold is 112dp of finger travel.
            val start = left + 40.dp.toPx()
            swipeRight(startX = start, endX = start + 260.dp.toPx(), durationMillis = 400)
        }
        rule.waitForIdle()
        assertEquals(incoming.id, (commands.args("startReply").single() as com.aether.feature.chat.model.MessageUiModel).id)
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w411dp-h891dp-xhdpi")
    fun shortPersianSwipeCancelsAndCommittedSwipeRepliesOnce() {
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                ConversationUnderTest(baseState, rows, commands)
            }
        }
        rule.waitForIdle()
        val bubble = rule.onNodeWithTag("message-${incoming.id}")
        bubble.performTouchInput {
            swipeLeft(startX = right - 50.dp.toPx(), endX = right - 85.dp.toPx(), durationMillis = 180)
        }
        rule.waitForIdle()
        assertTrue("startReply" !in commands.names())
        bubble.performTouchInput {
            swipeLeft(startX = right - 50.dp.toPx(), endX = right - 210.dp.toPx(), durationMillis = 250)
        }
        rule.waitForIdle()
        assertEquals(incoming.id, (commands.args("startReply").single() as com.aether.feature.chat.model.MessageUiModel).id)
    }

    @Test
    @Config(qualifiers = "fa-rIR-ldrtl-w411dp-h891dp-xhdpi")
    fun scrubbingPersianAudioMovesFromRightToLeftWithoutStartingAReply() {
        val positions = mutableListOf<Float>()
        var replies = 0
        rule.setContent {
            AetherTheme(palette = AetherPalette.ObsidianVelvet) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    SwipeToReply(enabled = true, onReply = { replies++ }) {
                        AetherAudioScrubber(
                            samples = persistentListOf(0.25f, 0.75f, 1f),
                            progress = 0f,
                            isPlaying = false,
                            speed = PlaybackSpeed.Normal,
                            durationLabel = "۰:۲۰",
                            durationMs = 20_000L,
                            onPlayPause = {},
                            onSeek = { positions += it },
                            onSpeedChange = {},
                        )
                    }
                }
            }
        }
        val track = rule.onNodeWithContentDescription("موقعیت پیام صوتی")
        track.performTouchInput {
            down(Offset(width * 0.9f, centerY))
            moveTo(Offset(width * 0.65f, centerY), 60L)
            moveTo(Offset(width * 0.25f, centerY), 60L)
        }
        rule.waitForIdle()
        rule.onNodeWithText("۰:۱۵").assertIsDisplayed()
        track.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(0.75f, positions.single(), 0.02f)
        assertEquals(0, replies)
    }

    @Test
    fun doubleTapSendsTheQuickReaction() {
        show()
        rule.onNodeWithTag("message-${incoming.id}").performTouchInput { doubleClick(center) }
        rule.waitForIdle()
        assertTrue("quickReact" in commands.names())
    }

    @Test
    fun longPressOpensReactionBarAndMenu() {
        show()
        rule.onNodeWithTag("message-${incoming.id}").performTouchInput { longClick(center) }
        rule.waitForIdle()
        rule.onNodeWithText("More reactions").assertIsDisplayed()
        rule.onNodeWithText("Reply").performClick()
        rule.waitForIdle()
        assertTrue("startReply" in commands.names())
    }

    @Test
    fun moreReactionsOpensTheEmojiPicker() {
        show()
        rule.onNodeWithTag("message-${incoming.id}").performTouchInput { longClick(center) }
        rule.waitForIdle()
        rule.onNodeWithText("More reactions").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("reaction-picker").assertExists()
        assertTrue("loadEmojiCatalog" in commands.names())
    }

    @Test
    fun reactionPillTogglesAndLongPressShowsReactors() {
        val reacted = incoming.copy(reactions = persistentListOf(ReactionPillUi("🔥", 2, includesSelf = true, pending = false)))
        commands.reactors = persistentListOf(ReactorUi("bob", "Bob", "🔥", isSelf = false), ReactorUi("me", "", "🔥", isSelf = true))
        show(timeline = listOf(item(reacted)))
        rule.onNodeWithText("🔥", substring = true).performClick()
        rule.waitForIdle()
        assertEquals("🔥", commands.args("toggleReaction")[1])
        rule.onNodeWithText("🔥", substring = true).performTouchInput { longClick(center) }
        rule.waitForIdle()
        rule.onNodeWithTag("reactors-list").assertExists()
        rule.onNodeWithText("Bob").assertExists()
    }

    @Test
    fun typingAndSending() {
        show(baseState.copy(composer = ComposerUi(text = "draft")))
        rule.onNodeWithTag("composer-input").performTextInput("!")
        assertTrue("onTextChange" in commands.names())
        rule.onNodeWithContentDescription("Send").performClick()
        rule.waitForIdle()
        assertEquals(listOf(false, null, false), commands.args("send"))
    }

    @Test
    fun longPressSendOffersSilentScheduledAndViewOnce() {
        show(baseState.copy(composer = ComposerUi(text = "psst")))
        rule.onNodeWithTag("composer-trailing").performTouchInput { longClick(center) }
        rule.waitForIdle()
        rule.onNodeWithTag("send-silent").assertExists()
        rule.onNodeWithTag("send-view-once").assertExists()
        rule.onNodeWithTag("send-schedule").assertExists()
        rule.onNodeWithTag("send-silent").performClick()
        rule.waitForIdle()
        assertEquals(listOf(true, null, false), commands.args("send"))
    }

    @Test
    fun emptyComposerShowsRecorderAndLongPressTogglesVideoCircle() {
        show()
        rule.onNodeWithContentDescription("Record voice message").assertIsDisplayed()
        rule.onNodeWithTag("composer-trailing").performTouchInput { longClick(center) }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Record video message").assertIsDisplayed()
    }

    @Test
    fun replyBarShowsQuotedMessageAndCancels() {
        val reply = com.aether.feature.chat.model.ReplyPreviewUi(incoming.id, "alice", false, "Hello there", MessageKind.TEXT)
        show(baseState.copy(composer = ComposerUi(replyTo = reply)))
        rule.onNodeWithTag("composer-context").assertIsDisplayed()
        rule.onNodeWithContentDescription("Cancel reply").performClick()
        assertTrue("cancelReply" in commands.names())
    }

    @Test
    fun pinnedBannerJumpsAndCyclesThroughPins() {
        val pins = persistentListOf(PinnedUi(own.id, "Hi Alice", MessageKind.TEXT), PinnedUi(incoming.id, "Hello there", MessageKind.TEXT))
        show(baseState.copy(pinned = pins))
        rule.onNodeWithText("Pinned message 1 of 2").assertIsDisplayed()
        rule.onNodeWithTag("pinned-banner").performClick()
        rule.waitForIdle()
        assertEquals(own.id, commands.args("onJumpTo").single())
        rule.onNodeWithText("Pinned message 2 of 2").assertIsDisplayed()
        rule.onNodeWithTag("pinned-banner").performClick()
        rule.waitForIdle()
        assertEquals(incoming.id, commands.args("onJumpTo").single())
    }

    @Test
    fun selectionBarOffersBatchActionsAndDeleteForEveryoneForOwnMessages() {
        show(baseState.copy(selection = persistentSetOf(own.id)))
        rule.onNodeWithTag("selection-bar").assertIsDisplayed()
        rule.onNodeWithTag("selection-forward").performClick()
        assertTrue("forward" in commands.names())
        rule.onNodeWithTag("selection-delete").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("delete-everyone").performClick()
        rule.waitForIdle()
        assertEquals(listOf(own.id), commands.args("revoke").single())
    }

    @Test
    fun attachSheetCreatesAQuizPoll() {
        show()
        rule.onNodeWithTag("composer-attach").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("attach-poll").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("poll-question").performTextInput("Capital of France?")
        rule.onNodeWithTag("poll-option-0").performTextInput("Lyon")
        rule.onNodeWithTag("poll-option-1").performTextInput("Paris")
        rule.onNodeWithTag("poll-quiz").performClick()
        rule.onNodeWithTag("poll-correct-1").performClick()
        rule.onNodeWithTag("poll-create").performClick()
        rule.waitForIdle()
        val poll = commands.args("sendContent").first() as OutgoingContent.Poll
        assertEquals(listOf("Lyon", "Paris"), poll.options)
        assertEquals(1, poll.correctOptionIndex)
    }

    @Test
    fun checklistComposerSendsItems() {
        show()
        rule.onNodeWithTag("composer-attach").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("attach-checklist").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("checklist-title").performTextInput("Trip")
        rule.onNodeWithTag("checklist-item-0").performTextInput("Passport")
        rule.onNodeWithTag("checklist-create").performClick()
        rule.waitForIdle()
        assertEquals(OutgoingContent.Checklist("Trip", listOf("Passport")), commands.args("sendContent").first())
    }

    @Test
    fun pollBubbleVotesAndOpensVoters() {
        val pollMessage = message(5, kind = MessageKind.POLL, body = "Lunch?", poll = samplePoll())
        show(timeline = listOf(item(pollMessage)))
        rule.onNodeWithText("Lunch?").assertIsDisplayed()
        rule.onNodeWithText("View votes").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("voters-list").assertExists()
    }

    @Test
    fun viewOnceViewerClosesAndConsumes() {
        val secret = message(6, viewOnce = true, body = "the secret")
        show(baseState.copy(viewOnce = secret))
        rule.onNodeWithTag("view-once-viewer").assertIsDisplayed()
        rule.onNodeWithText("the secret").assertIsDisplayed()
        rule.onNodeWithTag("view-once-close").performClick()
        assertTrue("closeViewOnce" in commands.names())
    }

    @Test
    fun threadChipOpensTheThread() {
        val root = incoming.copy(threadReplyCount = 3)
        show(
            baseState.copy(threadParticipants = kotlinx.collections.immutable.persistentMapOf(root.id to persistentListOf("bob"))),
            listOf(item(root)),
        )
        rule.onNodeWithTag("thread-${root.id}").performClick()
        assertTrue("openThread" in commands.names())
    }

    @Test
    @Config(qualifiers = "fa-rIR-w411dp-h891dp-xhdpi")
    fun persianVoiceCallButtonIsAccessibleAndStartsAudioOnly() {
        show()
        rule.onNodeWithTag("conversation-voice-call").assertIsDisplayed()
            .assertContentDescriptionEquals("تماس صوتی").performClick()
        assertEquals(listOf(false), commands.args("startCall"))
    }

    @Test
    fun headerCallButtonStartsVideoCall() {
        val navigated = mutableListOf<AetherDestination>()
        rule.setContent { ConversationUnderTest(baseState, rows, commands, navigated) }
        rule.onNodeWithContentDescription("Video call").performClick()
        assertEquals(listOf(true), commands.args("startCall"))
    }
    @Test
    fun burstsWithin90SecondsClusterTighterThanLaterMessages() {
        val a = message(11, atMillis = BASE_MILLIS, body = "burst one")
        val b = message(12, atMillis = BASE_MILLIS + 30_000, body = "burst two")
        val c = message(13, atMillis = BASE_MILLIS + 600_000, body = "much later")
        show(timeline = listOf(item(c), item(b), item(a)))
        // Measure the visible text: the bubble itself carries the cluster/group spacing inside the row.
        fun bounds(text: String) = rule.onNodeWithText(text).getUnclippedBoundsInRoot()
        val clusterGap = bounds("burst two").top - bounds("burst one").bottom
        val groupGap = bounds("much later").top - bounds("burst two").bottom
        assertTrue("cluster gap $clusterGap should be tighter than group gap $groupGap", clusterGap < groupGap)
    }

    @Test
    fun rightToLeftPutsIncomingOnTheRightAndOutgoingOnTheLeft() {
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { ConversationUnderTest(baseState, rows, commands) }
        }
        rule.waitForIdle()
        val width = rule.onRoot().getUnclippedBoundsInRoot().right
        assertTrue(rule.onNodeWithText("Hello there").getUnclippedBoundsInRoot().left > width / 2)
        assertTrue(rule.onNodeWithText("Hi Alice").getUnclippedBoundsInRoot().right < width / 2)
    }
}
