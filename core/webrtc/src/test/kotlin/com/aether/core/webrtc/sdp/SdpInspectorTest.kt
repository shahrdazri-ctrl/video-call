package com.aether.core.webrtc.sdp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SdpInspectorTest {
    private fun sdp(videoPort: Int, videoDir: String?) = buildString {
        append("v=0\r\no=- 1 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n")
        append("m=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=mid:0\r\na=sendrecv\r\n")
        append("m=video $videoPort UDP/TLS/RTP/SAVPF 96\r\na=mid:1\r\n")
        if (videoDir != null) append("a=$videoDir\r\n")
    }

    @Test
    fun `directions are read per media section`() {
        assertEquals(SdpInspector.Direction.SENDRECV, SdpInspector.direction(sdp(9, null), "video"))
        assertEquals(SdpInspector.Direction.RECVONLY, SdpInspector.direction(sdp(9, "recvonly"), "video"))
        assertEquals(SdpInspector.Direction.SENDRECV, SdpInspector.direction(sdp(9, "recvonly"), "audio"))
        assertNull(SdpInspector.direction(sdp(0, null), "video"), "port 0 = rejected m-line")
    }

    @Test
    fun `author sends only for sendrecv or sendonly`() {
        assertTrue(SdpInspector.authorSends(sdp(9, "sendonly"), "video"))
        assertFalse(SdpInspector.authorSends(sdp(9, "recvonly"), "video"))
        assertFalse(SdpInspector.authorSends(sdp(9, "inactive"), "video"))
        assertFalse(SdpInspector.authorSends(sdp(0, null), "video"))
    }
}
