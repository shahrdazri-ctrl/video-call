package com.aether.core.media.camera

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CameraMathTest {
    @Test
    fun exposureMappingIsAsymmetricAndInvertible() {
        assertEquals(0, CameraMath.exposureIndex(0f, -12, 6))
        assertEquals(6, CameraMath.exposureIndex(1f, -12, 6))
        assertEquals(-12, CameraMath.exposureIndex(-1f, -12, 6))
        assertEquals(-6, CameraMath.exposureIndex(-0.5f, -12, 6))
        assertEquals(6, CameraMath.exposureIndex(3f, -12, 6))
        assertEquals(-0.5f, CameraMath.exposureSlider(-6, -12, 6), 1e-6f)
        assertEquals(1f, CameraMath.exposureSlider(6, -12, 6), 1e-6f)
        assertEquals(0f, CameraMath.exposureSlider(0, 0, 0), 0f)
    }

    @Test
    fun pinchZoomClamps() {
        assertEquals(2f, CameraMath.pinchZoom(1f, 2f, 1f, 8f), 0f)
        assertEquals(8f, CameraMath.pinchZoom(6f, 2f, 1f, 8f), 0f)
        assertEquals(0.6f, CameraMath.pinchZoom(1f, 0.1f, 0.6f, 8f), 0f)
    }

    @Test
    fun evLabels() {
        assertEquals("+۰٫۷ نوردهی", CameraMath.evLabel(2, 1, 3))
        assertEquals("−۱٫۰ نوردهی", CameraMath.evLabel(-2, 1, 2))
        assertEquals("±۰٫۰ نوردهی", CameraMath.evLabel(0, 1, 3))
    }

    @Test
    fun carouselAddRemoveSelect() {
        var c = ShotCarousel()
        repeat(12) { c = c.add(CapturedShot(Uri.parse("file:///s$it.jpg"), isVideo = it % 2 == 1)) }
        assertEquals(ShotCarousel.MAX_SHOTS, c.shots.size)
        assertTrue(c.isFull)
        assertEquals(9, c.selected)
        c = c.select(3).remove(1)
        assertEquals(2, c.selected)
        assertEquals("file:///s3.jpg", c.current?.uri.toString())
        c = c.remove(c.shots.lastIndex)
        assertEquals(2, c.selected)
        var single = ShotCarousel().add(CapturedShot(Uri.parse("file:///x.jpg"), false))
        single = single.remove(0)
        assertNull(single.current)
        assertEquals(-1, single.selected)
    }
}
