package com.aether.core.media.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.aether.core.media.storage.MediaWorkspace
import com.aether.core.media.testing.TestDispatchers
import java.io.File
import java.util.Random
import kotlin.math.max
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ImageTranscoderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun transcoder(): ImageTranscoder {
        val ws = MediaWorkspace(tmp.newFolder("files"), tmp.newFolder("cache"))
        val open = { uri: Uri -> File(checkNotNull(uri.path)).inputStream() }
        return ImageTranscoder(BitmapLoader(open), ws, TestDispatchers(), open) { null }
    }

    /** A photo-like image: smooth gradients plus sensor-ish noise (hard to compress). */
    private fun photo(w: Int, h: Int, format: Bitmap.CompressFormat, name: String): File {
        val rnd = Random(7)
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val n = rnd.nextInt(24)
            val r = (x * 255 / w + n).coerceAtMost(255)
            val g = (y * 255 / h + n).coerceAtMost(255)
            val b = ((x + y) * 127 / (w + h) + n).coerceAtMost(255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        return tmp.newFile(name).also { f -> f.outputStream().use { bmp.compress(format, 95, it) } }
    }

    @Test
    fun standardTierFitsBudgetAndResolution() = runTest {
        val src = photo(2400, 1800, Bitmap.CompressFormat.PNG, "src.png")
        val out = transcoder().transcode(Uri.fromFile(src), ImageTier.STANDARD)
        assertTrue("size ${out.sizeBytes}", out.sizeBytes <= 120_000)
        assertTrue(out.withinBudget)
        assertTrue(max(out.width, out.height) <= 1600)
        assertEquals("image/webp", out.mimeType)
        val decoded = BitmapFactory.decodeFile(out.file.path)
        assertEquals(out.width, decoded.width)
    }

    @Test
    fun microTierStaysUnderTenKilobytes() = runTest {
        val src = photo(1200, 900, Bitmap.CompressFormat.PNG, "micro.png")
        val out = transcoder().transcode(Uri.fromFile(src), ImageTier.MICRO)
        assertTrue("size ${out.sizeBytes}", out.sizeBytes < 10_000)
        assertTrue(max(out.width, out.height) <= 320)
    }

    @Test
    fun originalKeepsPixelsButStripsLocation() = runTest {
        val src = photo(400, 300, Bitmap.CompressFormat.JPEG, "geo.jpg")
        ExifInterface(src).apply {
            setLatLong(48.8584, 2.2945)
            saveAttributes()
        }
        val out = transcoder().original(Uri.fromFile(src), "image/jpeg")
        assertEquals("image/jpeg", out.mimeType)
        assertEquals(400, out.width)
        assertNull(ExifInterface(out.file).latLong)
    }
}
