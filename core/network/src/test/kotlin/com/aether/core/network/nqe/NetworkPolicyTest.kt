package com.aether.core.network.nqe

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NetworkPolicyTest {
    @Test
    fun `offline queues locally, holds media and offers the local mesh`() {
        val p = NetworkPolicy.of(NetworkProfile.OFFLINE)
        assertTrue(p.messaging.queueOnly)
        assertTrue(p.media.holdTransfers)
        assertFalse(p.media.shouldAutoDownload(MediaClass.VOICE_NOTE, 1))
        assertFalse(p.calls.wanCallsAllowed)
        assertTrue(p.calls.offerLocalMesh)
    }

    @Test
    fun `survival 2G coalesces, suppresses typing and forces 6-8 kbps audio`() {
        val p = NetworkPolicy.of(NetworkProfile.SURVIVAL_2G)
        assertEquals(250, p.messaging.coalesceWindowMillis)
        assertEquals(TypingIndicatorMode.Suppressed, p.messaging.typing)
        assertTrue(p.messaging.receipts is ReceiptMode.Batched)
        assertEquals(LinkPreviewMode.ON_TAP, p.messaging.linkPreviews)
        assertTrue(p.media.autoDownloadMaxBytes.isEmpty())
        assertTrue(p.media.microPreviewFirst)
        assertTrue(p.calls.audioOnlyForced)
        assertNull(p.calls.video)
        val opus = p.calls.opus!!
        assertEquals(6 to 8, opus.minBitrateKbps to opus.maxBitrateKbps)
        assertEquals(60, opus.ptimeMillis)
        assertTrue(opus.dtx && opus.fec && opus.red)
    }

    @Test
    fun `constrained 3G throttles typing and caps video`() {
        val p = NetworkPolicy.of(NetworkProfile.CONSTRAINED_3G)
        assertEquals(TypingIndicatorMode.Throttled(4_000), p.messaging.typing)
        assertTrue(p.media.shouldAutoDownload(MediaClass.VOICE_NOTE, 900_000))
        assertTrue(p.media.shouldAutoDownload(MediaClass.IMAGE, 30 * 1024))
        assertFalse(p.media.shouldAutoDownload(MediaClass.IMAGE, 30 * 1024 + 1))
        assertFalse(p.media.shouldAutoDownload(MediaClass.VIDEO, 1))
        val opus = p.calls.opus!!
        assertEquals(12 to 16, opus.minBitrateKbps to opus.maxBitrateKbps)
        val video = p.calls.video!!
        assertEquals(144 to 240, video.minHeight to video.maxHeight)
        assertEquals(10 to 15, video.minFps to video.maxFps)
        assertTrue(video.svc)
        assertEquals(80, video.audioOnlyBelowKbps)
    }

    @Test
    fun `standard 4G and unlimited wifi`() {
        val lte = NetworkPolicy.of(NetworkProfile.STANDARD_4G)
        assertEquals(TypingIndicatorMode.RealTime, lte.messaging.typing)
        assertEquals(ReceiptMode.Immediate, lte.messaging.receipts)
        assertTrue(lte.media.shouldAutoDownload(MediaClass.IMAGE, 120 * 1024))
        assertFalse(lte.media.shouldAutoDownload(MediaClass.IMAGE, 120 * 1024 + 1))
        assertTrue(lte.media.tapToStreamVideo)
        assertEquals(24 to 32, lte.calls.opus!!.minBitrateKbps to lte.calls.opus!!.maxBitrateKbps)
        assertEquals(480 to 720, lte.calls.video!!.minHeight to lte.calls.video!!.maxHeight)
        assertTrue(lte.calls.video!!.simulcast)

        val wifi = NetworkPolicy.of(NetworkProfile.UNLIMITED_WIFI)
        assertTrue(wifi.media.shouldAutoDownload(MediaClass.VIDEO, 500L shl 20))
        assertTrue(wifi.media.preloadStories && wifi.media.backgroundBackup && wifi.messaging.multiDeviceHistorySync)
        assertEquals(48 to 64, wifi.calls.opus!!.minBitrateKbps to wifi.calls.opus!!.maxBitrateKbps)
        assertTrue(wifi.calls.opus!!.stereo)
        assertEquals(1080, wifi.calls.video!!.maxHeight)
        assertEquals(30 to 60, wifi.calls.video!!.minFps to wifi.calls.video!!.maxFps)
    }
}
