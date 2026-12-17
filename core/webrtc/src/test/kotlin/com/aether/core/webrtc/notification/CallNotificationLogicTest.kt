package com.aether.core.webrtc.notification

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CallNotificationLogicTest {
    @Test
    fun `heartbeat is a lub-dub at roughly 60 bpm`() {
        assertEquals(HeartbeatPattern.timingsMs.size, HeartbeatPattern.amplitudes.size)
        assertEquals(1_000L, HeartbeatPattern.periodMs)
        val pulses = HeartbeatPattern.amplitudes.filter { it > 0 }
        assertEquals(2, pulses.size)
        assertTrue(pulses[0] > pulses[1], "lub stronger than dub")
        assertTrue(HeartbeatPattern.amplitudes.all { it in 0..255 })
    }

    @Test
    fun `ringing calls declare phoneCall only`() {
        val types = CallServiceTypes.forCall(34, ringing = true, video = true, micGranted = true, cameraGranted = true)
        assertEquals(CallServiceTypes.PHONE_CALL, types)
    }

    @Test
    fun `connected video calls add microphone and camera when granted`() {
        val all = CallServiceTypes.forCall(34, ringing = false, video = true, micGranted = true, cameraGranted = true)
        assertEquals(CallServiceTypes.PHONE_CALL or CallServiceTypes.MICROPHONE or CallServiceTypes.CAMERA, all)
        val voice = CallServiceTypes.forCall(34, ringing = false, video = false, micGranted = true, cameraGranted = true)
        assertEquals(CallServiceTypes.PHONE_CALL or CallServiceTypes.MICROPHONE, voice)
        val noCamera = CallServiceTypes.forCall(34, ringing = false, video = true, micGranted = true, cameraGranted = false)
        assertEquals(CallServiceTypes.PHONE_CALL or CallServiceTypes.MICROPHONE, noCamera)
    }

    @Test
    fun `older platforms get the types they understand`() {
        assertEquals(0, CallServiceTypes.forCall(28, ringing = false, video = true, micGranted = true, cameraGranted = true))
        val q = CallServiceTypes.forCall(29, ringing = false, video = true, micGranted = true, cameraGranted = true)
        assertEquals(CallServiceTypes.PHONE_CALL, q)
    }
}
