package com.aether.core.media.sticker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.media.image.BitmapLoader
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/** Separates the foreground subject of a photo; returns an ARGB bitmap with a transparent background, or null. */
fun interface SubjectCutter {
    suspend fun cut(source: Bitmap): Bitmap?
}

/** On-device ML Kit Subject Segmentation (Play services module; downloaded on first use, never uploads images). */
class MlKitSubjectCutter @Inject constructor() : SubjectCutter {
    override suspend fun cut(source: Bitmap): Bitmap? {
        val segmenter = SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundBitmap().build())
        return try {
            segmenter.process(InputImage.fromBitmap(source, 0)).await().foregroundBitmap
        } catch (e: MlKitException) {
            SafeLogger.w(TAG, e) { "ML Kit segmentation unavailable (${e.errorCode})" }
            null
        } finally {
            segmenter.close()
        }
    }

    private companion object {
        const val TAG = "MlKitCutter"
    }
}

/**
 * Local fallback when ML Kit is unavailable (no Play services / module not downloaded): estimates the background as
 * everything 4-connected to the image border within a colour tolerance of the border's palette, keeps the rest as the
 * subject, and feathers the alpha edge. Works well for the typical "object on a plain backdrop" sticker photo.
 */
object AlphaMaskCutter : SubjectCutter {
    private const val TOLERANCE = 42
    private const val BORDER_SAMPLES = 64
    private const val MIN_SUBJECT_FRACTION = 0.02f

    override suspend fun cut(source: Bitmap): Bitmap? = maskSubject(source)

    fun maskSubject(source: Bitmap): Bitmap? {
        val w = source.width
        val h = source.height
        val px = IntArray(w * h)
        source.getPixels(px, 0, w, 0, 0, w, h)
        val palette = borderPalette(px, w, h)
        val background = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var head = 0
        var tail = 0
        fun seed(i: Int) {
            if (!background[i] && near(px[i], palette)) {
                background[i] = true
                queue[tail++] = i
            }
        }
        for (x in 0 until w) {
            seed(x)
            seed((h - 1) * w + x)
        }
        for (y in 0 until h) {
            seed(y * w)
            seed(y * w + w - 1)
        }
        while (head < tail) {
            val i = queue[head++]
            val x = i % w
            val y = i / w
            if (x > 0) seed(i - 1)
            if (x < w - 1) seed(i + 1)
            if (y > 0) seed(i - w)
            if (y < h - 1) seed(i + w)
        }
        val subject = background.count { !it }
        if (subject < MIN_SUBJECT_FRACTION * w * h) return null
        val out = IntArray(w * h)
        for (i in px.indices) {
            if (background[i]) continue
            val x = i % w
            val y = i / w
            // Feather: pixels touching the background get half alpha for a soft edge.
            val edge = (x > 0 && background[i - 1]) || (x < w - 1 && background[i + 1]) ||
                (y > 0 && background[i - w]) || (y < h - 1 && background[i + w])
            out[i] = if (edge) (px[i] and RGB_MASK) or HALF_ALPHA else px[i] or OPAQUE
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun borderPalette(px: IntArray, w: Int, h: Int): IntArray {
        val perimeter = 2 * (w + h)
        return IntArray(BORDER_SAMPLES) { k ->
            val p = k * perimeter / BORDER_SAMPLES
            when {
                p < w -> px[p]
                p < w + h -> px[(p - w).coerceAtMost(h - 1) * w + w - 1]
                p < 2 * w + h -> px[(h - 1) * w + (p - w - h).coerceAtMost(w - 1)]
                else -> px[(p - 2 * w - h).coerceAtMost(h - 1) * w]
            }
        }
    }

    private fun near(c: Int, palette: IntArray): Boolean = palette.any { p ->
        abs(Color.red(c) - Color.red(p)) + abs(Color.green(c) - Color.green(p)) + abs(Color.blue(c) - Color.blue(p)) <= TOLERANCE
    }

    private const val RGB_MASK = 0x00FFFFFF
    private const val HALF_ALPHA = 0x80000000.toInt()
    private const val OPAQUE = 0xFF000000.toInt()
}

/** "Create sticker from photo": cut the subject out (ML Kit, else local mask), trim, fit into 512×512 with margin. */
@Singleton
class StickerMaker internal constructor(
    private val loader: BitmapLoader,
    private val primary: SubjectCutter,
    private val dispatchers: AetherDispatchers,
) {
    @Inject
    constructor(@ApplicationContext context: Context, mlKit: MlKitSubjectCutter, dispatchers: AetherDispatchers) :
        this(BitmapLoader(context.contentResolver), mlKit, dispatchers)

    /** Returns a 512×512 transparent sticker bitmap, or null when no subject could be isolated. */
    suspend fun fromPhoto(uri: Uri): Bitmap? {
        val source = withContext(dispatchers.io) { loader.decode(uri, WORK_EDGE) }
        val cut = primary.cut(source) ?: withContext(dispatchers.default) { AlphaMaskCutter.maskSubject(source) }
        return cut?.let { withContext(dispatchers.default) { fitSticker(it) } }
    }

    internal companion object {
        private const val WORK_EDGE = 1024
        private const val MARGIN = 16
        private const val ALPHA_THRESHOLD = 16

        /** Crops to the opaque bounding box and centres it in a 512×512 canvas with a [MARGIN] px border. */
        fun fitSticker(cut: Bitmap): Bitmap? {
            val bounds = opaqueBounds(cut) ?: return null
            val edge = StickerPackStore.STICKER_EDGE
            val canvasBitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
            val avail = (edge - 2 * MARGIN).toFloat()
            val scale = min(avail / bounds.width(), avail / bounds.height())
            val dw = bounds.width() * scale
            val dh = bounds.height() * scale
            val dst = RectF((edge - dw) / 2, (edge - dh) / 2, (edge + dw) / 2, (edge + dh) / 2)
            Canvas(canvasBitmap).drawBitmap(cut, bounds, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            return canvasBitmap
        }

        fun opaqueBounds(b: Bitmap): Rect? {
            val w = b.width
            val h = b.height
            val px = IntArray(w * h)
            b.getPixels(px, 0, w, 0, 0, w, h)
            var l = w
            var t = h
            var r = -1
            var bt = -1
            for (y in 0 until h) {
                for (x in 0 until w) {
                    if (Color.alpha(px[y * w + x]) > ALPHA_THRESHOLD) {
                        l = min(l, x)
                        r = max(r, x)
                        t = min(t, y)
                        bt = max(bt, y)
                    }
                }
            }
            return if (r < 0) null else Rect(l, t, r + 1, bt + 1)
        }
    }
}
