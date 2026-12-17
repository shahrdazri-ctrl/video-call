package com.aether.core.webrtc.telecom

import android.telecom.Connection
import android.telecom.DisconnectCause
import android.telecom.VideoProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AetherConnectionTest {
    private class RecordingEvents : TelecomCallEvents {
        val log = mutableListOf<String>()
        override fun onAnswer(callId: String, withVideo: Boolean) {
            log += "answer:$callId:$withVideo"
        }
        override fun onReject(callId: String) {
            log += "reject:$callId"
        }
        override fun onDisconnect(callId: String) {
            log += "disconnect:$callId"
        }
        override fun onHold(callId: String, held: Boolean) {
            log += "hold:$held"
        }
        override fun onMuteRequested(callId: String, muted: Boolean) {
            log += "mute:$muted"
        }
        override fun onAudioEndpoint(callId: String, endpoint: TelecomAudioEndpoint) {
            log += "endpoint:$endpoint"
        }
        override fun onShowIncomingCallUi(callId: String) {
            log += "showUi"
        }
        override fun onSilence(callId: String) {
            log += "silence"
        }
        override fun onTelecomFailure(callId: String, incoming: Boolean) {
            log += "failure:$incoming"
        }
    }

    private val registry = TelecomCallRegistry()
    private val events = RecordingEvents().also { registry.events = it }

    private fun connection(video: Boolean = true) =
        AetherConnection(TelecomCallInfo("c1", "peer-1", "Alex", video = video, incoming = true), registry)

    @Test
    fun `is self managed voip with hold and video capabilities`() {
        val c = connection()
        assertEquals(Connection.PROPERTY_SELF_MANAGED, c.connectionProperties and Connection.PROPERTY_SELF_MANAGED)
        assertTrue(c.audioModeIsVoip)
        assertTrue(c.connectionCapabilities and Connection.CAPABILITY_SUPPORT_HOLD != 0)
        assertTrue(c.connectionCapabilities and Connection.CAPABILITY_SUPPORTS_VT_LOCAL_BIDIRECTIONAL != 0)
        assertEquals(VideoProfile.STATE_BIDIRECTIONAL, c.videoState)
        assertEquals("Alex", c.callerDisplayName)
        assertEquals("aether", c.address.scheme)
        assertEquals(c, registry.connection("c1"))
    }

    @Test
    fun `headset, watch and system ui actions are forwarded`() {
        val c = connection()
        c.onShowIncomingCallUi()
        c.onSilence()
        c.onAnswer(VideoProfile.STATE_AUDIO_ONLY)
        c.onAnswer()
        c.onReject()
        c.onDisconnect()
        assertEquals(
            listOf("showUi", "silence", "answer:c1:false", "answer:c1:true", "reject:c1", "disconnect:c1"),
            events.log,
        )
    }

    @Test
    fun `audio-only call never answers with video`() {
        connection(video = false).onAnswer(VideoProfile.STATE_BIDIRECTIONAL)
        assertEquals(listOf("answer:c1:false"), events.log)
    }

    @Test
    fun `gsm call waiting holds and resumes`() {
        val c = connection()
        c.markActive()
        c.onHold()
        assertEquals(Connection.STATE_HOLDING, c.state)
        c.onUnhold()
        assertEquals(Connection.STATE_ACTIVE, c.state)
        assertEquals(listOf("hold:true", "hold:false"), events.log)
    }

    @Test
    fun `disconnect removes the connection from the registry`() {
        val c = connection()
        c.markDisconnected(DisconnectCause.REMOTE)
        assertEquals(Connection.STATE_DISCONNECTED, c.state)
        assertNull(registry.connection("c1"))
        c.markDisconnected(DisconnectCause.LOCAL)
    }
}
