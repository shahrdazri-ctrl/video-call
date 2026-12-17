package com.aether.feature.auth.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.media.image.BitmapLoader
import com.aether.core.media.thumbhash.ThumbHashGenerator
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.withContext

/** A rendered, ready-to-upload profile photo; [preview] is the decoded 512 px square shown on screen. */
class RenderedAvatar(val webp: ByteArray, val thumbHash: ByteArray, val preview: Bitmap) {
    override fun toString(): String = "RenderedAvatar(bytes=${webp.size})"
}

/**
 * On-device photo work for the avatar studio: EXIF-aware sampled decode of the picked/captured image and the final
 * 512 × 512 WebP crop plus its ThumbHash. Nothing leaves the device unencrypted; all work is off the main thread.
 */
interface AvatarProcessor {
    /** Decodes the picked or captured photo (EXIF-rotated, bounded size). */
    suspend fun load(uri: Uri): Bitmap

    /** Crops [rect] of [source] into the final avatar. */
    suspend fun render(source: Bitmap, rect: CropRect): RenderedAvatar
}

class AvatarRenderer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: AetherDispatchers,
) : AvatarProcessor {
    private val loader = BitmapLoader(context.contentResolver)

    override suspend fun load(uri: Uri): Bitmap = withContext(dispatchers.io) { loader.decode(uri, MAX_SOURCE_EDGE) }

    override suspend fun render(source: Bitmap, rect: CropRect): RenderedAvatar =
        withContext(dispatchers.default) { renderNow(source, rect) }

    companion object {
        private const val MAX_SOURCE_EDGE = 2048
        private const val QUALITY = 85

        /** Draws [rect] of [source] into an [AvatarCrop.OUTPUT_PX] square and encodes it (pure; for tests too). */
        fun renderNow(source: Bitmap, rect: CropRect): RenderedAvatar {
            val out = Bitmap.createBitmap(AvatarCrop.OUTPUT_PX, AvatarCrop.OUTPUT_PX, Bitmap.Config.ARGB_8888)
            val src = RectF(rect.left, rect.top, rect.left + rect.size, rect.top + rect.size)
            val srcRect = Rect(src.left.roundToInt(), src.top.roundToInt(), src.right.roundToInt(), src.bottom.roundToInt())
            Canvas(out).drawBitmap(source, srcRect, Rect(0, 0, AvatarCrop.OUTPUT_PX, AvatarCrop.OUTPUT_PX), Paint(Paint.FILTER_BITMAP_FLAG))
            val bytes = ByteArrayOutputStream().use { stream ->
                @Suppress("DEPRECATION")
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    Bitmap.CompressFormat.WEBP
                }
                out.compress(format, QUALITY, stream)
                stream.toByteArray()
            }
            return RenderedAvatar(bytes, ThumbHashGenerator.fromBitmap(out), out)
        }
    }
}
