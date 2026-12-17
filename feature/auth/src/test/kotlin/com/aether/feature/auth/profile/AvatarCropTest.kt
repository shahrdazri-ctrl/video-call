package com.aether.feature.auth.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AvatarCropTest {
    private val landscape = CropState(imageWidth = 2000, imageHeight = 1000)

    @Test
    fun `at zoom one the centred short side fills the circle`() {
        val rect = AvatarCrop.sourceRect(landscape, 1f)
        assertEquals(1000f, rect.size, 0.01f)
        assertEquals(500f, rect.left, 0.01f)
        assertEquals(0f, rect.top, 0.01f)
    }

    @Test
    fun `panning is clamped so the circle never shows outside the photo`() {
        val far = AvatarCrop.transform(landscape, 1f, panX = 5f, panY = 5f, zoomChange = 1f)
        assertEquals(0.5f, far.offsetX, 0.001f)
        assertEquals(0f, far.offsetY, 0.001f)
        val rect = AvatarCrop.sourceRect(far, 1f)
        assertEquals(0f, rect.left, 0.01f)
    }

    @Test
    fun `zoom is bounded and narrows the source square`() {
        val zoomed = AvatarCrop.transform(landscape, 1f, 0f, 0f, zoomChange = 10f)
        assertEquals(AvatarCrop.MAX_ZOOM, zoomed.zoom)
        val rect = AvatarCrop.sourceRect(zoomed, 1f)
        assertEquals(250f, rect.size, 0.01f)
        assertEquals(875f, rect.left, 0.01f)
        assertEquals(375f, rect.top, 0.01f)
        assertEquals(1f, AvatarCrop.transform(zoomed, 1f, 0f, 0f, zoomChange = 0.01f).zoom)
    }

    @Test
    fun `zooming out pulls an edge pan back inside`() {
        val zoomedAndPanned = AvatarCrop.transform(landscape.copy(zoom = 2f), 1f, panX = 0f, panY = 10f, zoomChange = 1f)
        assertEquals(0.5f, zoomedAndPanned.offsetY, 0.001f)
        val back = AvatarCrop.transform(zoomedAndPanned, 1f, 0f, 0f, zoomChange = 0.5f)
        assertEquals(0f, back.offsetY, 0.001f)
        val rect = AvatarCrop.sourceRect(back, 1f)
        assertEquals(0f, rect.top, 0.01f)
    }

    @Test
    fun `the crop is independent of the viewport size`() {
        val state = landscape.copy(zoom = 2f, offsetX = 0.3f)
        val unit = AvatarCrop.sourceRect(state, 1f)
        val pixels = AvatarCrop.sourceRect(state.copy(offsetX = 0.3f * 640f), 640f)
        assertEquals(unit.left, pixels.left, 0.01f)
        assertEquals(unit.size, pixels.size, 0.01f)
    }
}
