package com.aether.core.media.thumbhash

import android.graphics.Bitmap
import android.graphics.Color
import com.aether.core.designsystem.placeholder.ThumbHash
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ThumbHashGeneratorTest {
    @Test
    fun targetSizeKeepsAspectWithin100() {
        assertEquals(100 to 75, ThumbHashGenerator.targetSize(4000, 3000))
        assertEquals(56 to 100, ThumbHashGenerator.targetSize(1080, 1920))
        assertEquals(40 to 20, ThumbHashGenerator.targetSize(40, 20))
    }

    @Test
    fun argbUnpacksToRgba() {
        val rgba = ThumbHashGenerator.argbToRgba(intArrayOf(Color.argb(10, 20, 30, 40)))
        assertEquals(listOf(20, 30, 40, 10), rgba.map { it.toInt() and 0xFF })
    }

    @Test
    fun largeBitmapDownsamplesAndEncodes() {
        val bitmap = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(20, 160, 90))
        val hash = ThumbHashGenerator.fromBitmap(bitmap)
        val avg = ThumbHash.averageColor(hash)
        assertEquals(20f / 255, avg.r, 0.03f)
        assertEquals(160f / 255, avg.g, 0.03f)
        assertEquals(90f / 255, avg.b, 0.03f)
        assertTrue(ThumbHash.approximateAspectRatio(hash) > 1f)
        assertTrue(!bitmap.isRecycled)
    }
}
