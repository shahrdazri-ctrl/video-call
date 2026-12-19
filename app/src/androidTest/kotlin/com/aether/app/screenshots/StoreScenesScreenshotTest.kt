package com.aether.app.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aether.app.inPersian
import com.aether.core.designsystem.avatar.AvatarUiModel
import com.aether.core.designsystem.avatar.StoryRingState
import com.aether.core.designsystem.icon.MessageTickStatus
import com.aether.core.designsystem.theme.AetherPalette
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.webrtc.audio.AudioRoute
import com.aether.core.webrtc.group.GroupCallPhase
import com.aether.core.webrtc.group.layout.GroupLayoutMode
import com.aether.core.webrtc.group.layout.GroupLayoutPlanner
import com.aether.core.webrtc.session.CallDirectionKind
import com.aether.core.webrtc.session.CallPeer
import com.aether.core.webrtc.session.CallPhase
import com.aether.core.webrtc.session.CallTelemetry
import com.aether.core.webrtc.session.CallUiState
import com.aether.feature.calls.active.ActiveCallActions
import com.aether.feature.calls.active.ActiveCallScreen
import com.aether.feature.calls.active.CallScreenMapper
import com.aether.feature.calls.group.GroupCallActions
import com.aether.feature.calls.group.GroupCallScreen
import com.aether.feature.calls.group.GroupCallTestTags
import com.aether.feature.calls.group.GroupCallUiModel
import com.aether.feature.calls.group.GroupTileUi
import com.aether.feature.calls.group.ReactionUi
import com.aether.feature.home.model.ActivityKind
import com.aether.feature.home.model.ChatKind
import com.aether.feature.home.model.ChatPreview
import com.aether.feature.home.model.ChatRowUi
import com.aether.feature.home.model.HomeUiState
import com.aether.feature.home.model.LiveActivity
import com.aether.feature.home.model.PreviewKind
import com.aether.feature.home.model.StoryChipUi
import com.aether.feature.home.ui.HomeActions
import com.aether.feature.home.ui.HomeScreen
import com.aether.feature.settings.root.SettingsProfileUi
import com.aether.feature.settings.root.SettingsRootScreen
import com.aether.feature.settings.root.SettingsRootUiState
import com.aether.feature.stories.common.StoryCardStyle
import com.aether.feature.stories.common.StoryFont
import com.aether.feature.stories.common.StoryGradient
import com.aether.feature.stories.viewer.SlideKind
import com.aether.feature.stories.viewer.StorySlideUi
import com.aether.feature.stories.viewer.StoryViewerActions
import com.aether.feature.stories.viewer.StoryViewerScreen
import com.aether.feature.stories.viewer.StoryViewerUiState
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Store screenshots of the shipped screens, rendered on the device with its real GPU, fonts and density.
 *
 * The screens are the production composables (`HomeScreen`, `ActiveCallScreen`, `GroupCallScreen`,
 * `StoryViewerScreen`, `SettingsRootScreen`) fed with fixed sample UI state, because a store run has no account and
 * no backend to fill them. The sample people and messages below exist only in this test source set.
 */
@RunWith(AndroidJUnit4::class)
class StoreScenesScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private fun shoot(name: String, palette: AetherPalette = AetherPalette.ObsidianVelvet, content: @Composable () -> Unit) {
        // The test host is a plain ComponentActivity, without MainActivity's Persian configuration.
        rule.setContent {
            val host = LocalContext.current
            val persian = remember(host) { host.inPersian() }
            CompositionLocalProvider(
                LocalContext provides persian,
                LocalConfiguration provides persian.resources.configuration,
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                AetherTheme(palette = palette, content = content)
            }
        }
        rule.waitForIdle()
        assertTrue(StoreScreenshots.capture(rule, name).length() > 0)
    }

    @Test
    fun home() = shoot("02_home") { HomeScreen(Samples.home, Samples.homeActions) }

    @Test
    fun voiceCall() = shoot("03_voice_call") {
        ActiveCallScreen(CallScreenMapper.map(Samples.voiceCall, Samples.CONNECTED_AT + Samples.CALL_ELAPSED_MILLIS), ActiveCallActions())
    }

    @Test
    fun groupCall() {
        val model = mutableStateOf(GroupCallUiModel())
        shoot("04_group_call") {
            GroupCallScreen(
                model.value,
                GroupCallActions(onSurfaceSize = { width, height, _ ->
                    model.value = Samples.groupCall(width, height)
                }),
            )
        }
        listOf("a", "b", "c", "d").forEach { id ->
            rule.onNodeWithTag(GroupCallTestTags.tile(id)).assertIsDisplayed()
        }
    }

    @Test
    fun story() = shoot("05_story") { StoryViewerScreen(Samples.story, StoryViewerActions()) }

    @Test
    fun settings() = shoot("06_settings", AetherPalette.PorcelainStudio) {
        SettingsRootScreen(Samples.settings, onNavigate = {}, onBack = {})
    }

    private object Samples {
        const val CONNECTED_AT = 1_700_000_000_000L
        const val CALL_ELAPSED_MILLIS = 252_000L

        private fun row(
            id: String,
            title: String,
            preview: ChatPreview,
            time: String,
            unread: Int = 0,
            pinned: Boolean = false,
            kind: ChatKind = ChatKind.Direct,
            activity: LiveActivity? = null,
            tick: MessageTickStatus? = null,
        ) = ChatRowUi(
            id = id,
            title = title,
            avatar = AvatarUiModel(id = id, displayName = title),
            kind = kind,
            preview = preview,
            timeLabel = time,
            unread = unread,
            mentions = 0,
            markedUnread = false,
            muted = false,
            pinned = pinned,
            draft = null,
            activity = activity,
            tick = tick,
        )

        private fun text(body: String, fromSelf: Boolean = false, sender: String? = null) =
            ChatPreview.Message(PreviewKind.Text, body, fromSelf = fromSelf, sender = sender)

        private fun story(id: String, name: String, fullName: String, unseen: Int) = StoryChipUi(
            id,
            name,
            AvatarUiModel(id, fullName, story = if (unseen > 0) StoryRingState.Unseen else StoryRingState.Seen),
            isSelf = false,
            unseen = unseen,
        )

        val home = HomeUiState(
            loading = false,
            pinned = persistentListOf(
                row(
                    "c-amara",
                    "سارا امیری",
                    text("ساعت هشت می‌بینمت"),
                    "۱۸:۴۲",
                    unread = 2,
                    pinned = true,
                    activity = LiveActivity(ActivityKind.Typing, null),
                ),
                row(
                    "c-trip",
                    "سفر شیراز",
                    ChatPreview.Message(PreviewKind.Photo, "باغ ارم", fromSelf = false, sender = "باران"),
                    "۱۷:۰۵",
                    unread = 5,
                    pinned = true,
                    kind = ChatKind.Group,
                ),
            ),
            chats = persistentListOf(
                row("c-bjorn", "آرمان کیانی", text("عکس‌ها رو فرستادم", fromSelf = true), "۱۶:۲۰", tick = MessageTickStatus.Read),
                row("c-dalia", "دریا نوری", ChatPreview.Message(PreviewKind.Voice, null, fromSelf = false, sender = null), "سه‌شنبه", 1),
                row("c-studio", "کارگاه طراحی", text("رنگ‌های تازه رو دیدی؟", sender = "مینا"), "دوشنبه", kind = ChatKind.Group),
                row("c-radio", "رادیو شب", text("ترانه‌های امشب"), "یکشنبه", kind = ChatKind.Channel),
            ),
            stories = persistentListOf(
                story("u-amara", "سارا", "سارا امیری", unseen = 2),
                story("u-chen", "باران", "باران مرادی", unseen = 1),
                story("u-bjorn", "آرمان", "آرمان کیانی", unseen = 0),
            ),
            archivedCount = 3,
            totalUnread = 8,
            self = AvatarUiModel(id = "me", displayName = "من"),
        )

        val homeActions = HomeActions(
            onOpenChat = {},
            onSearch = {},
            onAddContact = {},
            onSettings = {},
            onMyStory = {},
            onOpenStory = {},
            onArchived = {},
        )

        val voiceCall = CallUiState(
            callId = "store-call",
            peer = CallPeer(ByteArray(16) { (it + 1).toByte() }, "سارا امیری"),
            direction = CallDirectionKind.OUTGOING,
            phase = CallPhase.CONNECTED,
            videoCall = false,
            localVideoEnabled = false,
            remoteVideoActive = false,
            audioRoute = AudioRoute.EARPIECE,
            availableAudioRoutes = persistentListOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER),
            connectedAtMillis = CONNECTED_AT,
            telemetry = CallTelemetry("opus", null, 780, 12f, 8, 8, relayed = true, signalBars = 1),
        )

        fun groupCall(width: Int, height: Int): GroupCallUiModel {
            val members = listOf(
                GroupTileUi("a", "من", isLocal = true, micOn = false),
                GroupTileUi("b", "سارا امیری", isLocal = false, glow = 0.8f),
                GroupTileUi("c", "باران مرادی", isLocal = false, handRaised = true),
                GroupTileUi("d", "دریا نوری", isLocal = false),
            )
            val grid = GroupLayoutPlanner.layout(members.map { it.id }, GroupLayoutMode.GRID, width, height)
            return GroupCallUiModel(
                phase = GroupCallPhase.CONNECTED,
                title = "سفر شیراز",
                mode = grid.mode,
                tiles = grid.tiles.mapIndexed { index, rect ->
                    members[index].copy(x = rect.x, y = rect.y, width = rect.width, height = rect.height)
                }.toImmutableList(),
                participantCount = members.size,
                reactions = persistentListOf(ReactionUi(1, "🎉", "سارا امیری")),
            )
        }

        val story = StoryViewerUiState(
            loading = false,
            authorId = "u-amara",
            author = AvatarUiModel("u-amara", "سارا امیری"),
            isOwn = false,
            slides = persistentListOf(
                StorySlideUi(
                    id = "s-1",
                    kind = SlideKind.TextCard,
                    text = "صبح شیراز با بوی بهارنارنج شروع شد.",
                    style = StoryCardStyle(StoryFont.Serif, StoryGradient.Ember.colors),
                    imagePath = null,
                    isPreview = false,
                    thumbHash = null,
                    minutesAgo = 42,
                    durationMs = 5_000,
                    viewCount = 0,
                ),
            ),
            index = 0,
            paused = true,
        )

        val settings = SettingsRootUiState(
            SettingsProfileUi(id = "me", displayName = "کیان نوری", about = "تا جمعه شیرازم", username = null),
        )
    }
}
