package com.aether.core.media.image

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.media.storage.MediaWorkspace
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.withContext

/** Adaptive output tiers (Phase 122). Budgets are hard ceilings for the size-targeting search. */
enum class ImageTier(val maxEdge: Int, val targetBytes: Int, val minQuality: Int, val maxQuality: Int) {
    /** `SURVIVAL_2G` tap-to-peek micro-preview: 320 px, < 10 KB. */
    MICRO(320, 10_000, 10, 80),

    /** Default send tier: 1600 px, < 120 KB. */
    STANDARD(1600, 120_000, 35, 88),

    /** "Send HD": 2560 px, ≤ 1.8 MB. */
    HD(2560, 1_800_000, 70, 95),
}

/** The composer's quality toggle. */
enum class ImageSendQuality { STANDARD, HD, ORIGINAL }

enum class ImageFormat(val mimeType: String, val extension: String) {
    WEBP("image/webp", "webp"),
    AVIF("image/avif", "avif"),
}

class TranscodedImage(
    val file: File,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val quality: Int,
    /** False when even the floor quality at the smallest allowed scale overflowed the tier budget. */
    val withinBudget: Boolean,
) {
    val sizeBytes: Long get() = file.length()
}

/**
 * Phase 122 — client-side adaptive image transcoder: every gallery image becomes a < 10 KB 320 px micro-preview and a
 * < 120 KB 1600 px standard image (or a ≤ 1.8 MB 2560 px HD image), WebP everywhere and AVIF on API 34+ devices with a
 * hardware AV1 encoder (AVIF is kept only when it beats WebP for the same budget). "Original" sends the untouched
 * file bytes with GPS EXIF stripped (metadata-only edit, pixels stay lossless).
 */
@Singleton
class ImageTranscoder internal constructor(
    private val loader: BitmapLoader,
    private val workspace: MediaWorkspace,
    private val dispatchers: AetherDispatchers,
    private val openOriginal: (Uri) -> java.io.InputStream,
    private val avifEncoder: () -> Av1StillEncoder?,
) {
    @Inject
    constructor(@ApplicationContext context: Context, workspace: MediaWorkspace, dispatchers: AetherDispatchers) : this(
        BitmapLoader(context.contentResolver),
        workspace,
        dispatchers,
        { uri -> context.contentResolver.openInputStream(uri) ?: throw IOException("cannot open $uri") },
        { Av1StillEncoder.createOrNull() },
    )

    private val avif by lazy { avifEncoder() }

    /** Encodes [uri] into [tier]; AVIF is attempted when [allowAvif] and the device can encode it. */
    suspend fun transcode(uri: Uri, tier: ImageTier, allowAvif: Boolean = true): TranscodedImage = withContext(dispatchers.default) {
        val base = loader.decode(uri, tier.maxEdge)
        try {
            encodeTier(base, tier, allowAvif)
        } finally {
            base.recycle()
        }
    }

    /** Encodes an already-decoded bitmap (camera captures, editor output); the bitmap is not recycled. */
    suspend fun transcode(bitmap: Bitmap, tier: ImageTier, allowAvif: Boolean = true): TranscodedImage = withContext(dispatchers.default) {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= tier.maxEdge) {
            encodeTier(bitmap, tier, allowAvif)
        } else {
            val (w, h) = BitmapLoader.scaledSize(bitmap.width, bitmap.height, tier.maxEdge)
            val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
            try {
                encodeTier(scaled, tier, allowAvif)
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }
        }
    }

    /** "Send Original": byte-exact copy, minus location metadata. */
    suspend fun original(uri: Uri, mimeType: String?): TranscodedImage = withContext(dispatchers.io) {
        val bounds = loader.bounds(uri)
        val ext = when (mimeType ?: bounds.mimeType) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/heic", "image/heif" -> "heic"
            "image/gif" -> "gif"
            "image/avif" -> "avif"
            else -> "bin"
        }
        val out = workspace.newOutgoingFile(ext)
        openOriginal(uri).use { input -> out.outputStream().use { input.copyTo(it) } }
        if (ext == "jpg" || ext == "png" || ext == "webp") stripLocation(out)
        val mime = mimeType ?: bounds.mimeType ?: "application/octet-stream"
        TranscodedImage(out, mime, bounds.orientedWidth, bounds.orientedHeight, quality = 100, withinBudget = true)
    }

    private fun encodeTier(base: Bitmap, tier: ImageTier, allowAvif: Boolean): TranscodedImage {
        val scaledCache = HashMap<Float, Bitmap>()
        fun at(scale: Float): Bitmap = if (scale >= 1f) {
            base
        } else {
            scaledCache.getOrPut(scale) {
                Bitmap.createScaledBitmap(base, max(1, (base.width * scale).roundToInt()), max(1, (base.height * scale).roundToInt()), true)
            }
        }
        try {
            val webp = QualitySearch.search(tier.targetBytes, tier.minQuality, tier.maxQuality) { q, s -> encodeWebp(at(s), q) }
            var chosen = webp to ImageFormat.WEBP
            val encoder = if (allowAvif) avif else null
            if (encoder != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val avifResult = runCatching {
                    QualitySearch.search(tier.targetBytes, tier.minQuality, tier.maxQuality) { q, s ->
                        encoder.encode(at(s), q) ?: throw IOException("avif unavailable")
                    }
                }.getOrNull()
                // Prefer AVIF only when it fits and keeps more pixels/quality than WebP within the same budget.
                if (avifResult != null && prefersAvif(avifResult, webp)) {
                    chosen = avifResult to ImageFormat.AVIF
                }
            }
            val (outcome, format) = chosen
            val scale = kotlin.math.abs(outcome.scale)
            val image = at(scale)
            val file = workspace.newOutgoingFile(format.extension)
            file.writeBytes(outcome.bytes)
            if (!outcome.fitsBudget) SafeLogger.w(TAG) { "tier $tier over budget: ${outcome.bytes.size} bytes" }
            return TranscodedImage(file, format.mimeType, image.width, image.height, outcome.quality, outcome.fitsBudget)
        } finally {
            scaledCache.values.forEach { if (it !== base) it.recycle() }
        }
    }

    private fun prefersAvif(avif: QualitySearch.Outcome, webp: QualitySearch.Outcome): Boolean = when {
        !avif.fitsBudget -> false
        !webp.fitsBudget -> true
        avif.scale != webp.scale -> avif.scale > webp.scale
        else -> avif.bytes.size < webp.bytes.size
    }

    private fun stripLocation(file: File) {
        try {
            val exif = ExifInterface(file)
            GPS_TAGS.forEach { exif.setAttribute(it, null) }
            exif.saveAttributes()
        } catch (e: IOException) {
            SafeLogger.w(TAG, e) { "could not strip location metadata" }
        }
    }

    companion object {
        private const val TAG = "ImageTranscoder"

        private val GPS_TAGS = listOf(
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_GPS_PROCESSING_METHOD,
            ExifInterface.TAG_GPS_AREA_INFORMATION,
        )

        @Suppress("DEPRECATION")
        fun encodeWebp(bitmap: Bitmap, quality: Int): ByteArray {
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                Bitmap.CompressFormat.WEBP
            }
            val out = ByteArrayOutputStream(64 * 1024)
            // Pre-R WEBP is lossy for quality < 100; the search never asks for 100.
            check(bitmap.compress(format, quality.coerceAtMost(99), out)) { "webp encode failed" }
            return out.toByteArray()
        }
    }
}
