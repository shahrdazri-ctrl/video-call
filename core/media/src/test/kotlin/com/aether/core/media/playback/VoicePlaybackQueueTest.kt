package com.aether.core.media.playback

import android.net.Uri
import com.aether.core.designsystem.audio.PlaybackSpeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoicePlaybackQueueTest {
    private fun track(key: String) = VoiceTrack(key, Uri.parse("file:///v/$key.ogg"), 1_000, "Ada")

    private val run = listOf(track("a"), track("b"), track("c"), track("d"))

    @Test
    fun startingAtQueuesOnlyFollowingNotes() {
        val q = VoicePlaybackQueue.startingAt(run, "b")
        assertEquals(listOf("b", "c", "d"), q.tracks.map { it.key })
        assertEquals("b", q.current?.key)
        assertTrue(q.hasNext)
        assertFalse(q.hasPrevious)
    }

    @Test
    fun advanceWalksTheRunThenEmpties() {
        var q = VoicePlaybackQueue.startingAt(run, "c")
        q = q.advance()
        assertEquals("d", q.current?.key)
        assertFalse(q.hasNext)
        assertNull(q.advance().current)
        assertEquals("c", q.previous().current?.key)
    }

    @Test
    fun retainKeepsCurrentOrJumpsToNextSurvivor() {
        val q = VoicePlaybackQueue.startingAt(run, "a").advance()
        assertEquals("b", q.retain(setOf("a", "b", "d")).current?.key)
        val jumped = q.retain(setOf("a", "d"))
        assertEquals("d", jumped.current?.key)
        assertNull(q.retain(setOf("a")).current)
    }

    @Test
    fun stateProgressAndSeekMath() {
        val s = VoicePlaybackState(queue = VoicePlaybackQueue.startingAt(run, "a"), positionMs = 250, durationMs = 1_000)
        assertEquals(0.25f, s.progress, 0f)
        assertEquals(0.25f, s.progressFor("a"), 0f)
        assertEquals(0f, s.progressFor("b"), 0f)
        assertEquals(1_000L, s.seekTarget(1.5f))
        assertEquals(500L, s.seekTarget(0.5f))
        assertEquals(PlaybackSpeed.Fast, s.speed.next())
    }

    @Test
    fun proximityRoutingPrefersHeadset() {
        assertEquals(AudioRoute.HEADSET, ProximityRoutingPolicy.route(isNear = true, headsetConnected = true))
        assertEquals(AudioRoute.EARPIECE, ProximityRoutingPolicy.route(isNear = true, headsetConnected = false))
        assertEquals(AudioRoute.SPEAKER, ProximityRoutingPolicy.route(isNear = false, headsetConnected = false))
        assertTrue(ProximityRoutingPolicy.isNear(0f, 1f))
        assertFalse(ProximityRoutingPolicy.isNear(1f, 1f))
        assertFalse(ProximityRoutingPolicy.isNear(8f, 10f))
        assertTrue(ProximityRoutingPolicy.isNear(3f, 10f))
    }
}
