package com.aether.feature.auth.profile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AvatarRendererTest {
    /** 800 × 400: red left half, blue right half. */
    private fun source(): Bitmap = Bitmap.createBitmap(800, 400, Bitmap.Config.ARGB_8888).apply {
        val canvas = Canvas(this)
        canvas.drawColor(Color.RED)
        canvas.drawRect(400f, 0f, 800f, 400f, Paint().apply { color = Color.BLUE })
    }

    @Test
    fun rendersExactlyTheCroppedSquareAs512PxWebp() {
        val state = AvatarCrop.transform(CropState(800, 400), 1f, panX = -10f, panY = 0f, zoomChange = 1f)
        val avatar = AvatarRenderer.renderNow(source(), AvatarCrop.sourceRect(state, 1f))

        assertEquals("RIFF", avatar.webp.copyOfRange(0, 4).decodeToString())
        assertEquals("WEBP", avatar.webp.copyOfRange(8, 12).decodeToString())
        val decoded = BitmapFactory.decodeByteArray(avatar.webp, 0, avatar.webp.size)
        assertEquals(AvatarCrop.OUTPUT_PX, decoded.width)
        assertEquals(AvatarCrop.OUTPUT_PX, decoded.height)
        val pixel = decoded.getPixel(256, 256)
        assertTrue("expected blue, got ${Integer.toHexString(pixel)}", Color.blue(pixel) > 200 && Color.red(pixel) < 60)
        assertEquals(AvatarCrop.OUTPUT_PX, avatar.preview.width)
        assertTrue(avatar.thumbHash.isNotEmpty())
        assertTrue(avatar.webp.size < 1 shl 20)
    }

    @Test
    fun theDescriptionNeverPrintsImageBytes() {
        val avatar = AvatarRenderer.renderNow(source(), CropRect(0f, 0f, 400f))
        assertEquals("RenderedAvatar(bytes=${avatar.webp.size})", avatar.toString())
    }
}
