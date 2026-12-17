package com.aether.core.media.gallery

import android.Manifest
import android.net.Uri
import com.aether.core.media.image.ImageSendQuality
import com.aether.core.media.network.MediaNetworkProfile
import com.aether.core.media.video.VideoPreset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DataCostEstimatorTest {
    private fun photo(w: Int, h: Int, size: Long) = GalleryItem(Uri.parse("content://m/$w$h"), false, w, h, size, 0, 0, "image/jpeg")

    private fun video(ms: Long, size: Long) = GalleryItem(Uri.parse("content://v/$ms"), true, 1920, 1080, size, ms, 0, "video/mp4")

    @Test
    fun twelveMegapixelPhotoCostsTensOfKbStandardAndMegabytesHd() {
        val item = photo(4000, 3000, 4_500_000)
        val cost = DataCostEstimator.estimate(listOf(item), MediaNetworkProfile.SURVIVAL_2G, ImageSendQuality.STANDARD)
        // 1600×1200 × 0.06 B/px ≈ 115 KB (under the 120 KB budget) + micro-preview.
        assertEquals(1600L * 1200 * 6 / 100 + 6_000, cost.adaptiveBytes)
        // HD: 2560×1920 × 0.3 B/px ≈ 1.47 MB (inside the 1.8 MB ceiling).
        assertEquals(2560L * 1920 * 3 / 10 + 6_000, cost.hdBytes)
        assertTrue(cost.hdBytes > 10 * cost.adaptiveBytes)
    }

    @Test
    fun smallSourcesNeverCostMoreThanTheirBytes() {
        val tiny = photo(640, 480, 20_000)
        assertEquals(20_000L + 6_000, DataCostEstimator.imageBytes(tiny, ImageSendQuality.HD))
        assertEquals(20_000L + 6_000, DataCostEstimator.imageBytes(tiny, ImageSendQuality.ORIGINAL))
    }

    @Test
    fun videoPresetFollowsTheLink() {
        assertEquals(VideoPreset.DATA_SAVER, DataCostEstimator.adaptiveVideo(MediaNetworkProfile.SURVIVAL_2G, ImageSendQuality.STANDARD))
        assertEquals(VideoPreset.STANDARD, DataCostEstimator.adaptiveVideo(MediaNetworkProfile.UNLIMITED_WIFI, ImageSendQuality.STANDARD))
        assertEquals(VideoPreset.HD, DataCostEstimator.adaptiveVideo(MediaNetworkProfile.SURVIVAL_2G, ImageSendQuality.HD))
        val clip = video(10_000, 50_000_000)
        val cost = DataCostEstimator.estimate(listOf(clip), MediaNetworkProfile.CONSTRAINED_3G, ImageSendQuality.STANDARD)
        assertEquals(VideoPreset.DATA_SAVER.estimatedBytes(10_000), cost.adaptiveBytes)
        assertEquals(VideoPreset.HD.estimatedBytes(10_000), cost.hdBytes)
        assertEquals(1_000L, DataCostEstimator.bytes(video(10_000, 1_000), ImageSendQuality.STANDARD, VideoPreset.HD))
    }

    @Test
    fun permissionsPerPlatform() {
        assertArrayEquals(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), GalleryPermissions.required(30))
        assertEquals(2, GalleryPermissions.required(33).size)
        assertTrue(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED in GalleryPermissions.required(34))
    }
}
