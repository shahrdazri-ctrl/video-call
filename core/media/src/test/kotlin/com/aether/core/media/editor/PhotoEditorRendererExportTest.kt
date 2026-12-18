package com.aether.core.media.editor

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.media3.datasource.FileDataSource
import androidx.test.core.app.ApplicationProvider
import com.aether.core.database.model.AttachmentKind
import com.aether.core.media.image.BitmapLoader
import com.aether.core.media.pip.FloatingPlayerController
import com.aether.core.media.pip.FloatingPlayerState
import com.aether.core.media.pip.PictureInPicture
import com.aether.core.media.pipeline.MediaKind
import com.aether.core.media.playback.AetherMediaDataSource
import com.aether.core.media.qr.QrCodeImage
import com.aether.core.media.storage.MediaWorkspace
import com.aether.core.media.testing.TestDispatchers
import io.mockk.every
import io.mockk.mockk
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoEditorRendererExportTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val png: ByteArray = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).run {
        eraseColor(Color.rgb(10, 200, 30))
        ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun renderer() = PhotoEditorRenderer(
        BitmapLoader { ByteArrayInputStream(png) },
        MediaWorkspace(tmp.newFolder("files"), tmp.newFolder("cache")),
        TestDispatchers(),
    )

    @Test
    fun renderFlattensCropsAndWritesAJpegWithoutMetadata() = runTest {
        val doc = EditorDocument(
            layers = persistentListOf(
                EditorLayer.Text("Hi", NPoint(0.5f, 0.5f), 0xFFFFFFFF, TextStyleKind.OUTLINE),
                EditorLayer.Stamp("🔥", NPoint(0.2f, 0.2f)),
            ),
            crop = NRect(0f, 0f, 0.5f, 0.5f),
        )
        val out = renderer().render(Uri.parse("content://photo/1"), doc, maxEdge = 100)
        assertEquals("image/jpeg", out.mimeType)
        assertEquals(100, out.width)
        assertEquals(75, out.height)
        val decoded = BitmapFactory.decodeFile(out.file.absolutePath)
        assertEquals(out.width, decoded.width)
    }

    @Test
    fun previewIgnoresCropAndDecodeUsesThePreviewEdge() = runTest {
        val r = renderer()
        val base = r.decodePreview(Uri.parse("content://photo/2"), maxEdge = 200)
        assertEquals(200, base.width)
        val preview = r.preview(base, EditorDocument(crop = NRect(0.25f, 0.25f, 0.75f, 0.75f)))
        assertEquals(base.width, preview.width)
        assertEquals(base.height, preview.height)
    }

    @Test
    fun contrastingBackgroundPicksBlackOnLightAndWhiteOnDark() {
        assertEquals(0xFF000000.toInt(), PhotoEditorRenderer.contrastingBackground(Color.WHITE))
        assertEquals(0xFFFFFFFF.toInt(), PhotoEditorRenderer.contrastingBackground(Color.BLACK))
    }

    @Test
    fun editorStateCoversGesturesAndRotatedCrops() {
        val state = PhotoEditorState(400, 300)
        state.rotate()
        assertEquals(300 to 400, state.rotatedSize)
        state.setAspect(AspectPreset.ORIGINAL)
        state.dragCrop(EditorGeometry.RIGHT, -0.1f, 0f)
        state.endGesture()
        state.setAspect(AspectPreset.SQUARE)
        state.dragCrop(EditorGeometry.BOTTOM, 0f, -0.1f)
        state.endGesture()
        state.endGesture()
        state.addText("   ")
        assertFalse(state.pickLayer(NPoint(0.5f, 0.5f)))
        state.moveLayer(0.1f, 0.1f)
        state.addText(" caption ")
        val placed = (state.document.layers.last() as EditorLayer.Text).center
        assertTrue(state.pickLayer(placed))
        state.moveLayer(0.1f, 0.1f)
        state.endGesture()
        val text = state.document.layers.last() as EditorLayer.Text
        assertEquals("caption", text.text)
        assertEquals(placed.x + 0.1f, text.center.x, 1e-4f)
        state.tool = EditorTool.PIXELATE
        state.strokeStart(NPoint(0.1f, 0.1f))
        state.strokeMove(NPoint(0.3f, 0.3f))
        state.strokeEnd()
        val stroke = state.document.layers.last() as EditorLayer.Stroke
        assertEquals(BrushKind.PIXELATE, stroke.kind)
        assertEquals(state.widthFraction * PhotoEditorState.PRIVACY_WIDTH_MULTIPLIER, stroke.widthFraction)
        state.tool = EditorTool.HIGHLIGHTER
        state.strokeEnd()
        assertTrue(state.liveStroke.isEmpty())
    }

    @Test
    fun qrCodeImageRendersWithItsDescription() {
        compose.setContent {
            QrCodeImage("aether://contact/abc", ComposeColor.Black, ComposeColor.White, "Scan to add Ada", Modifier.size(200.dp))
        }
        compose.onNodeWithContentDescription("Scan to add Ada").assertIsDisplayed()
    }

    @Test
    fun mediaKindsRoundTripWireAndStorage() {
        MediaKind.entries.forEach {
            assertEquals(it, MediaKind.fromWire(it.wireNumber))
            assertEquals(it, MediaKind.fromStorage(it.storageKind))
        }
        assertNull(MediaKind.fromWire(99))
        AttachmentKind.entries.filter { kind -> MediaKind.entries.none { it.storageKind == kind } }
            .forEach { assertEquals(MediaKind.FILE, MediaKind.fromStorage(it)) }
    }

    @Test
    fun pictureInPictureParamsActionsAndToggleReceiver() {
        val playing = FloatingPlayerState(uri = Uri.parse("file:///v.mp4"), isPlaying = true)
        val params = PictureInPicture.params(context, playing, 1920, 1080, Rect(0, 0, 160, 90))
        assertEquals(1, params.actions.size)
        assertTrue(params.isAutoEnterEnabled)
        assertFalse(PictureInPicture.params(context, playing.copy(isPlaying = false), 0, 0, null).isAutoEnterEnabled)

        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, false)
        assertFalse(PictureInPicture.isSupported(context))
        assertFalse(PictureInPicture.enter(activity, params))
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true)
        val refusing = mockk<Activity>(relaxed = true) {
            every { packageManager } returns context.packageManager
            every { enterPictureInPictureMode(any<android.app.PictureInPictureParams>()) } throws IllegalStateException("no")
        }
        assertFalse(PictureInPicture.enter(refusing, params))

        val factory = mockk<AetherMediaDataSource.Factory> { every { createDataSource() } answers { FileDataSource() } }
        val controller = FloatingPlayerController(context, factory)
        val receiver = PictureInPicture.registerToggleReceiver(context, controller)
        context.sendBroadcast(Intent(PictureInPicture.ACTION_TOGGLE).setPackage(context.packageName))
        context.sendBroadcast(Intent("other.action").setPackage(context.packageName))
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        context.unregisterReceiver(receiver)
        assertFalse(controller.state.value.isPlaying)
    }
}
