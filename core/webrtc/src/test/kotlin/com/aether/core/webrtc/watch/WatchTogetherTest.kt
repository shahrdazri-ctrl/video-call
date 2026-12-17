package com.aether.core.webrtc.watch

import com.aether.core.common.time.FakeClock
import com.aether.core.webrtc.session.CallControlMessage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WatchTogetherTest {
    @Test
    fun `codec round-trips and never collides with call control messages`() {
        val messages = listOf(
            WatchMessage.State(42, true, 61_000, 1_700_000_000_000, 1f, 3),
            WatchMessage.Ping(5),
            WatchMessage.Pong(5, 7, 8),
        )
        messages.forEach {
            val bytes = WatchMessage.encode(it)
            assertEquals(it, WatchMessage.decode(bytes))
            assertNull(CallControlMessage.decode(bytes))
        }
        assertNull(WatchMessage.decode(CallControlMessage.Muted(true).encode()))
        val badRate = WatchMessage.encode(WatchMessage.State(1, true, 0, 0, 9f, 1))
        assertNull(WatchMessage.decode(badRate))
    }

    @Test
    fun `clock offset uses the lowest-rtt round trip`() {
        val est = ClockOffsetEstimator()
        // Peer clock is +500 ms; one-way delay 20 ms, then a congested sample.
        est.add(WatchMessage.Pong(t0 = 1_000, t1 = 1_520, t2 = 1_521), t3 = 1_041)
        est.add(WatchMessage.Pong(t0 = 2_000, t1 = 2_900, t2 = 2_901), t3 = 2_441)
        assertEquals(500L, est.offsetMs)
        assertEquals(40L, est.rttMs)
    }

    @Test
    fun `drift policy seeks, nudges or toggles play state`() {
        val state = WatchMessage.State(1, true, 10_000, stampMs = 5_000, rate = 1f, seq = 1)
        assertEquals(12_000, WatchSyncPolicy.expectedPosition(state, localNowMs = 6_500, offsetMs = 500))
        assertEquals(SyncAction.Seek(12_000, true), WatchSyncPolicy.decide(state, 14_000, true, 6_500, 500))
        assertEquals(SyncAction.Nudge(0.95f), WatchSyncPolicy.decide(state, 12_300, true, 6_500, 500))
        assertEquals(SyncAction.Nudge(1.05f), WatchSyncPolicy.decide(state, 11_700, true, 6_500, 500))
        assertEquals(SyncAction.Nudge(1f), WatchSyncPolicy.decide(state, 12_030, true, 6_500, 500))
        assertEquals(SyncAction.SetPlaying(true, 12_000), WatchSyncPolicy.decide(state, 12_000, false, 6_500, 500))
        val paused = state.copy(playing = false)
        assertEquals(SyncAction.None, WatchSyncPolicy.decide(paused, 10_010, false, 9_999, 0))
    }

    private class FakePlayer(val clock: FakeClock) : WatchPlayer {
        var base = 0L
        var baseAt = 0L
        var running = false
        var speed = 1f
        val seeks = mutableListOf<Long>()
        override val positionMs: Long get() = if (running) base + ((clock.nowMillis() - baseAt) * speed).toLong() else base
        override val isPlaying: Boolean get() = running
        override fun seekTo(positionMs: Long) {
            seeks += positionMs
            base = positionMs
            baseAt = clock.nowMillis()
        }
        override fun setPlaying(playing: Boolean) {
            base = positionMs
            baseAt = clock.nowMillis()
            running = playing
        }
        override fun setRate(rate: Float) {
            base = positionMs
            baseAt = clock.nowMillis()
            speed = rate
        }
    }

    @Test
    fun `two members converge on play, seek and pause`() = runTest {
        val clockA = FakeClock(startMillis = 1_000_000)
        val clockB = FakeClock(startMillis = 1_000_300)
        val toA = MutableSharedFlow<WatchEnvelope>(extraBufferCapacity = 64)
        val toB = MutableSharedFlow<WatchEnvelope>(extraBufferCapacity = 64)
        val playerA = FakePlayer(clockA)
        val playerB = FakePlayer(clockB)
        val a = WatchTogetherSession(backgroundScope, clockA, "a", 7, playerA, toA, { toB.tryEmit(WatchEnvelope("a", it)) })
        val b = WatchTogetherSession(backgroundScope, clockB, "b", 7, playerB, toB, { toA.tryEmit(WatchEnvelope("b", it)) })
        runCurrent()
        a.seek(30_000)
        a.play()
        runCurrent()
        assertTrue(playerB.isPlaying)
        val before = playerA.positionMs.toDouble()
        assertEquals(before, playerB.positionMs.toDouble(), 400.0, "B follows A within the clock skew before offsets settle")

        repeat(3) {
            clockA.advanceBy(2_000)
            clockB.advanceBy(2_000)
            advanceTimeBy(2_001)
        }
        assertEquals(playerA.positionMs.toDouble(), playerB.positionMs.toDouble(), 80.0)

        b.pause()
        runCurrent()
        assertTrue(!playerA.isPlaying)
        assertEquals(playerB.positionMs, playerA.positionMs)
        assertEquals(3L, a.shared.value?.seq)
        a.close()
        b.close()
    }
}
