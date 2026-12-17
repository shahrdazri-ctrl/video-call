package com.aether.feature.calls.active

import android.net.Uri
import com.aether.core.common.time.FakeClock
import com.aether.core.common.toHex
import com.aether.core.webrtc.audio.ns.NoiseSuppressionMode
import com.aether.core.webrtc.session.CallPhase
import com.aether.core.webrtc.session.VideoUpgradeRequest
import com.aether.core.webrtc.watch.WatchMessage
import com.aether.core.webrtc.watch.WatchPlayer
import com.aether.feature.calls.testing.FakeAudioFeatures
import com.aether.feature.calls.testing.FakeIdentity
import com.aether.feature.calls.testing.FakeOneToOneEngine
import com.aether.feature.calls.testing.MainDispatcherExtension
import com.aether.feature.calls.testing.PeerId
import com.aether.feature.calls.testing.callState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@OptIn(ExperimentalCoroutinesApi::class)
class ActiveCallViewModelTest {
    @JvmField
    @RegisterExtension
    val main = MainDispatcherExtension()

    private val engine = FakeOneToOneEngine()
    private val audio = FakeAudioFeatures()
    private val clock = FakeClock(1_700_000_065_000L)

    private fun TestScope.viewModel(): ActiveCallViewModel {
        val vm = ActiveCallViewModel(engine, audio, FakeIdentity(), { _: Uri -> 42L }, clock)
        backgroundScope.launch { vm.state.collect {} }
        backgroundScope.launch { vm.pipSpec.collect {} }
        runCurrent()
        return vm
    }

    @Test
    fun liveCallShowsElapsedTimeAndTicksEverySecond() = runTest(main.dispatcher) {
        engine.state.value = callState(CallPhase.CONNECTED)
        val vm = viewModel()
        assertEquals(CallStage.LIVE, vm.state.value.call?.stage)
        assertEquals("1:05", vm.state.value.call?.elapsed)
        clock.advanceBy(1_000)
        advanceTimeBy(1_001)
        assertEquals("1:06", vm.state.value.call?.elapsed)
    }

    @Test
    fun escalationConsentIsShownAndRoutedToTheEngine() = runTest(main.dispatcher) {
        engine.state.value = callState().copy(incomingVideoRequest = VideoUpgradeRequest("Alex Rivera"))
        val vm = viewModel()
        assertEquals("Alex Rivera", vm.state.value.call?.videoRequestFrom)
        vm.acceptVideo()
        vm.declineVideo()
        assertEquals(listOf("acceptVideo", "declineVideo"), engine.calls)
    }

    @Test
    fun videoButtonRequestsEscalationOnVoiceAndTurnsCameraOffOnVideo() = runTest(main.dispatcher) {
        engine.state.value = callState(video = false)
        val vm = viewModel()
        vm.toggleVideo()
        engine.state.value = callState(video = true)
        runCurrent()
        vm.toggleVideo()
        assertEquals(listOf("video:true", "video:false"), engine.calls)
    }

    @Test
    fun pendingAndDeclinedEscalationAreReflected() = runTest(main.dispatcher) {
        engine.state.value = callState().copy(outgoingVideoRequestPending = true)
        val vm = viewModel()
        assertTrue(vm.state.value.call!!.outgoingVideoRequestPending)
        engine.state.value = callState().copy(videoRequestDeclined = true)
        runCurrent()
        assertTrue(vm.state.value.call!!.videoRequestDeclined)
    }

    @Test
    fun endedCallLingersThenFinishes() = runTest(main.dispatcher) {
        engine.state.value = callState(CallPhase.CONNECTED)
        val vm = viewModel()
        engine.state.value = null
        runCurrent()
        assertEquals(CallStage.ENDED, vm.state.value.call?.stage)
        assertFalse(vm.state.value.finished)
        advanceTimeBy(ActiveCallViewModel.ENDED_LINGER_MS + 1)
        assertTrue(vm.state.value.finished)
    }

    @Test
    fun noCallAtAllFinishesAfterTheIdleTimeout() = runTest(main.dispatcher) {
        val vm = viewModel()
        assertNull(vm.state.value.call)
        advanceTimeBy(ActiveCallViewModel.IDLE_TIMEOUT_MS + 1)
        assertTrue(vm.state.value.finished)
    }

    @Test
    fun outgoingCallIsPlacedOnlyOnce() = runTest(main.dispatcher) {
        val vm = viewModel()
        vm.startOutgoing(PeerId, video = true)
        vm.startOutgoing(PeerId, video = true)
        assertEquals(listOf("start:${PeerId.toHex()}:true"), engine.calls)
        runCurrent()
        assertEquals(CallStage.CALLING, vm.state.value.call?.stage)
    }

    @Test
    fun controlsAreIgnoredOnceTheCallEnded() = runTest(main.dispatcher) {
        engine.state.value = callState(CallPhase.ENDED)
        val vm = viewModel()
        vm.toggleMute()
        vm.hangUp()
        assertTrue(engine.calls.isEmpty())
    }

    @Test
    fun noiseModeAndCaptionsFollowTheFeatures() = runTest(main.dispatcher) {
        engine.state.value = callState()
        val vm = viewModel()
        vm.setNoiseMode(NoiseSuppressionMode.VOICE_ISOLATION)
        runCurrent()
        assertEquals(NoiseSuppressionMode.VOICE_ISOLATION, vm.state.value.call?.noiseMode)
        vm.toggleCaptions()
        runCurrent()
        assertTrue(vm.state.value.captions.enabled)
        vm.toggleCaptions()
        runCurrent()
        assertFalse(vm.state.value.captions.enabled)
    }

    @Test
    fun pipIsOfferedOnlyForLiveVideoCalls() = runTest(main.dispatcher) {
        engine.state.value = callState(video = false)
        val vm = viewModel()
        assertNull(vm.pipSpec.value)
        engine.state.value = callState(video = true)
        vm.onRemoteResolution(1280, 720)
        runCurrent()
        val spec = vm.pipSpec.value
        assertNotNull(spec)
        assertEquals(1280 to 720, spec!!.aspectNumerator to spec.aspectDenominator)
    }

    @Test
    fun peerWatchStateInvitesAndOpeningMediaStartsTheSession() = runTest(main.dispatcher) {
        engine.state.value = callState()
        val vm = viewModel()
        engine.appDataFlow.emit(WatchMessage.encode(WatchMessage.State(42L, true, 0L, clock.nowMillis(), 1f, 1L)))
        runCurrent()
        assertTrue(vm.state.value.watch.peerStarted)
        val player = RecordingPlayer()
        val session = vm.watchSession(backgroundScope, 42L, player)
        session.play()
        runCurrent()
        assertTrue(player.playingNow)
        assertTrue(engine.sent.any { WatchMessage.decode(it) is WatchMessage.State })
        session.close()
    }

    private class RecordingPlayer : WatchPlayer {
        var playingNow = false
        override var positionMs: Long = 0
        override val isPlaying: Boolean get() = playingNow
        override fun seekTo(positionMs: Long) {
            this.positionMs = positionMs
        }

        override fun setPlaying(playing: Boolean) {
            playingNow = playing
        }

        override fun setRate(rate: Float) = Unit
    }
}
