package com.aether.core.webrtc.degradation

import com.aether.core.common.time.FakeClock
import com.aether.core.webrtc.net.CallNetworkProfile
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DegradationMonitorTest {
    @Test
    fun `polls every second and degrades a starving link`() = runTest {
        val clock = FakeClock()
        val trace = LinkTrace()
        var second = 0
        var polls = 0
        val monitor = DegradationMonitor(source = {
            polls++
            trace.next(second++, bandwidthBps = 30_000, lossFraction = 0.25)
        }, clock = clock)
        monitor.start(backgroundScope)
        runCurrent()
        repeat(4) {
            clock.advanceBy(1_000)
            advanceTimeBy(1_000)
            runCurrent()
        }
        assertEquals(5, polls)
        assertEquals(DegradationPhase.AUDIO_FIRST, monitor.state.value.phase)
        assertNotNull(monitor.metrics.value)
        monitor.stop()
    }

    @Test
    fun `failing stats source does not crash the loop`() = runTest {
        val monitor = DegradationMonitor(source = { error("pc closed") }, clock = FakeClock())
        monitor.pollOnce()
        assertEquals(DegradationPhase.VIDEO, monitor.state.value.phase)
    }

    @Test
    fun `profile change is reflected immediately`() = runTest {
        val monitor = DegradationMonitor(source = { null }, clock = FakeClock())
        monitor.setProfile(CallNetworkProfile.SURVIVAL_2G)
        assertEquals(AudioOnlyReason.NETWORK_PROFILE, monitor.state.value.reason)
        monitor.setProfile(CallNetworkProfile.UNLIMITED_WIFI)
        monitor.setUserSaver(true)
        assertEquals(AudioOnlyReason.USER_SAVER, monitor.state.value.reason)
    }
}
