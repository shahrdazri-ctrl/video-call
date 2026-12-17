package com.aether.feature.calls.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import com.aether.core.designsystem.theme.AetherPalette
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.webrtc.audio.ns.NoiseSuppressionMode
import com.aether.core.webrtc.captions.CaptionStatus
import com.aether.core.webrtc.pip.CallBannerModel
import com.aether.core.webrtc.session.CallDirectionKind
import com.aether.core.webrtc.session.CallPhase
import com.aether.core.webrtc.session.CallTelemetry
import com.aether.core.webrtc.session.VideoUpgradeRequest
import com.aether.feature.calls.active.ActiveCallActions
import com.aether.feature.calls.active.ActiveCallScreen
import com.aether.feature.calls.active.CallScreenMapper
import com.aether.feature.calls.active.CaptionsUiModel
import com.aether.feature.calls.group.GroupCallActions
import com.aether.feature.calls.group.GroupCallScreen
import com.aether.feature.calls.group.SampleGroupModels
import com.aether.feature.calls.history.CallHistoryScreen
import com.aether.feature.calls.history.HistoryFilter
import com.aether.feature.calls.ptt.PttPhase
import com.aether.feature.calls.ptt.PttScreenModel
import com.aether.feature.calls.ptt.PushToTalkScreen
import com.aether.feature.calls.testing.HistorySamples
import com.aether.feature.calls.testing.callState
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val CONNECTED_AT = 1_700_000_000_000L
private val Telemetry = CallTelemetry("opus", null, 84, 1.5f, 18, 22, relayed = false, signalBars = 3)

/** Every call surface the snapshot suite covers. */
enum class CallScreenSample(val palette: AetherPalette) {
    VoiceLive(AetherPalette.ObsidianVelvet) {
        @Composable
        override fun Render() = ActiveCallScreen(
            CallScreenMapper.map(callState(connectedAt = CONNECTED_AT).copy(telemetry = Telemetry), CONNECTED_AT + 252_000),
            ActiveCallActions(),
        )
    },
    IncomingVideo(AetherPalette.ObsidianVelvet) {
        @Composable
        override fun Render() = ActiveCallScreen(
            CallScreenMapper.map(callState(CallPhase.RINGING_LOCAL, video = true, direction = CallDirectionKind.INCOMING), 0),
            ActiveCallActions(),
        )
    },
    EscalationConsent(AetherPalette.ObsidianVelvet) {
        @Composable
        override fun Render() = ActiveCallScreen(
            CallScreenMapper.map(callState().copy(incomingVideoRequest = VideoUpgradeRequest("Alex Rivera")), CONNECTED_AT + 61_000),
            ActiveCallActions(),
        )
    },
    CaptionsAndIsolation(AetherPalette.ObsidianVelvet) {
        @Composable
        override fun Render() = ActiveCallScreen(
            CallScreenMapper.map(callState().copy(screenSharing = true), CONNECTED_AT + 61_000, NoiseSuppressionMode.VOICE_ISOLATION),
            ActiveCallActions(),
            captions = CaptionsUiModel(CaptionStatus.RUNNING, persistentListOf("so the build is green again", "nice, ship it")),
        )
    },
    GroupGrid(AetherPalette.ObsidianVelvet) {
        @Composable
        override fun Render() = GroupCallScreen(SampleGroupModels.grid(), GroupCallActions())
    },
    GroupSpotlight(AetherPalette.ObsidianVelvet) {
        @Composable
        override fun Render() = GroupCallScreen(SampleGroupModels.spotlight(), GroupCallActions())
    },
    PushToTalk(AetherPalette.ObsidianVelvet) {
        @Composable
        override fun Render() = PushToTalkScreen(PttScreenModel(PttPhase.REMOTE_TALKING, talkerName = "Bea Okafor"), {}, {}, {})
    },
    History(AetherPalette.PorcelainStudio) {
        @Composable
        override fun Render() = CallHistoryScreen(
            filter = HistoryFilter.ALL,
            unreadMissed = 1,
            calls = flowOf(PagingData.from(HistorySamples.rows)).collectAsLazyPagingItems(),
            banner = CallBannerModel("c0ffee", "Alex Rivera", "4:12", muted = true, video = false, pulsing = false),
            onFilter = {},
            onCallBack = {},
            onOpenCall = {},
            onBack = {},
        )
    },
    ;

    @Composable
    abstract fun Render()
}

/** Right-to-left layout, and the largest (200 %) Android font scale. */
enum class CallSnapshotVariant(val direction: LayoutDirection, val fontScale: Float) {
    Rtl(LayoutDirection.Rtl, 1f),
    FontScale200(LayoutDirection.Ltr, 2f),
}

/**
 * Golden screenshots of the call surfaces. Record with `./gradlew :feature:calls:recordRoborazziDebug`, verify with
 * `:feature:calls:verifyRoborazziDebug`.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class CallsScreenshotTest(private val screen: CallScreenSample, private val variant: CallSnapshotVariant) {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun snapshot() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalLayoutDirection provides variant.direction,
                LocalDensity provides Density(density.density, density.fontScale * variant.fontScale),
            ) {
                AetherTheme(palette = screen.palette) {
                    Box(Modifier.testTag(TAG).fillMaxSize()) { screen.Render() }
                }
            }
        }
        rule.mainClock.advanceTimeBy(SETTLE_MILLIS)
        rule.waitForIdle()
        rule.onNodeWithTag(TAG).captureRoboImage("src/test/snapshots/${variant.name}/${screen.name}.png")
    }

    companion object {
        private const val TAG = "calls-snapshot-root"
        private const val SETTLE_MILLIS = 3_000L

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}_{1}")
        fun parameters(): List<Array<Any>> = CallScreenSample.entries.flatMap { screen ->
            CallSnapshotVariant.entries.map { arrayOf(screen, it) }
        }
    }
}
