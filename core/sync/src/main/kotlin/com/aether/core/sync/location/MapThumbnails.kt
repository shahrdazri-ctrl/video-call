package com.aether.core.sync.location

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import com.aether.core.common.dispatchers.AetherDispatchers
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.tan
import kotlinx.coroutines.withContext

/**
 * Web-Mercator geometry for the offline map thumbnail: world pixel coordinates at a zoom level and the ground
 * resolution, so the accuracy ring and the graticule are drawn to scale without any tile download.
 */
object MapProjection {
    private const val TILE = 256.0
    private const val EARTH_CIRCUMFERENCE_METERS = 40_075_016.686
    private const val MAX_LATITUDE = 85.05112878

    fun worldX(longitude: Double, zoom: Int): Double = (longitude + 180.0) / 360.0 * TILE * (1 shl zoom)

    fun worldY(latitude: Double, zoom: Int): Double {
        val lat = Math.toRadians(latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE))
        return (1.0 - ln(tan(lat) + 1.0 / cos(lat)) / PI) / 2.0 * TILE * (1 shl zoom)
    }

    fun metersPerPixel(latitude: Double, zoom: Int): Double =
        EARTH_CIRCUMFERENCE_METERS * cos(Math.toRadians(latitude)) / (TILE * (1 shl zoom))

    /** Graticule spacing in degrees so that about four lines cross a thumbnail of [widthPx] at [zoom]. */
    fun gridStepDegrees(zoom: Int, widthPx: Int): Double {
        val degreesAcross = widthPx * 360.0 / (TILE * (1 shl zoom))
        val raw = degreesAcross / GRID_LINES
        val magnitude = Math.pow(10.0, floor(Math.log10(raw)))
        return listOf(1.0, 2.0, 5.0, 10.0).map { it * magnitude }.first { it >= raw }
    }

    private const val GRID_LINES = 4
}

/**
 * Renders a small, schematic map thumbnail for a location message entirely on device (no tile server sees where the
 * user is): a graticule at street zoom, the accuracy ring to scale and a pin. WebP, a few KB, stored in app-private
 * storage and reused for the same rounded coordinates.
 */
class MapThumbnails(
    private val directory: File,
    private val dispatchers: AetherDispatchers,
) {
    suspend fun render(latitude: Double, longitude: Double, accuracyMeters: Float?): String? = withContext(dispatchers.io) {
        val file = File(directory, fileName(latitude, longitude, accuracyMeters))
        if (file.isFile && file.length() > 0) return@withContext file.absolutePath
        runCatching {
            directory.mkdirs()
            val bitmap = draw(latitude, longitude, accuracyMeters)
            val tmp = File(directory, file.name + ".tmp")
            tmp.outputStream().use { out -> bitmap.compress(webp(), QUALITY, out) }
            bitmap.recycle()
            if (!tmp.renameTo(file)) tmp.delete()
            file.absolutePath.takeIf { file.isFile }
        }.getOrNull()
    }

    private fun draw(latitude: Double, longitude: Double, accuracyMeters: Float?): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(LAND)
        val cx = MapProjection.worldX(longitude, ZOOM)
        val cy = MapProjection.worldY(latitude, ZOOM)
        val step = MapProjection.gridStepDegrees(ZOOM, WIDTH)
        val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = GRID
            strokeWidth = 2f
        }
        val left = longitude - WIDTH * 360.0 / (TILE * (1 shl ZOOM))
        var lon = floor(left / step) * step
        while (lon <= longitude + (longitude - left)) {
            val x = (MapProjection.worldX(lon, ZOOM) - cx + WIDTH / 2.0).toFloat()
            canvas.drawLine(x, 0f, x, HEIGHT.toFloat(), grid)
            lon += step
        }
        var lat = floor((latitude - step * GRID_SPAN) / step) * step
        while (lat <= latitude + step * GRID_SPAN) {
            val y = (MapProjection.worldY(lat, ZOOM) - cy + HEIGHT / 2.0).toFloat()
            canvas.drawLine(0f, y, WIDTH.toFloat(), y, grid)
            lat += step
        }
        val centerX = WIDTH / 2f
        val centerY = HEIGHT / 2f
        accuracyMeters?.takeIf { it > 0f }?.let { meters ->
            val radius = (meters / MapProjection.metersPerPixel(latitude, ZOOM)).toFloat().coerceIn(MIN_RING, max(WIDTH, HEIGHT).toFloat())
            canvas.drawCircle(centerX, centerY, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = RING_FILL })
            canvas.drawCircle(
                centerX,
                centerY,
                radius,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = RING_STROKE
                    style = Paint.Style.STROKE
                    strokeWidth = 2f
                },
            )
        }
        val pin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PIN }
        val path = Path().apply {
            moveTo(centerX, centerY)
            lineTo(centerX - PIN_RADIUS * 0.8f, centerY - PIN_RADIUS * 1.6f)
            lineTo(centerX + PIN_RADIUS * 0.8f, centerY - PIN_RADIUS * 1.6f)
            close()
        }
        canvas.drawPath(path, pin)
        canvas.drawCircle(centerX, centerY - PIN_RADIUS * 2f, PIN_RADIUS, pin)
        canvas.drawCircle(centerX, centerY - PIN_RADIUS * 2f, PIN_RADIUS / 2.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LAND })
        return bitmap
    }

    @Suppress("DEPRECATION")
    private fun webp(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP

    private fun fileName(latitude: Double, longitude: Double, accuracyMeters: Float?): String =
        String.format(Locale.ROOT, "%.5f_%.5f_%d.webp", latitude, longitude, (accuracyMeters ?: 0f).toInt())

    private companion object {
        const val WIDTH = 384
        const val HEIGHT = 216
        const val ZOOM = 16
        const val TILE = 256.0
        const val QUALITY = 70
        const val GRID_SPAN = 3
        const val PIN_RADIUS = 14f
        const val MIN_RING = 6f
        const val LAND = 0xFFEFF3EC.toInt()
        const val GRID = 0xFFD5DDD2.toInt()
        const val RING_FILL = 0x332F7D5B
        const val RING_STROKE = 0x992F7D5B.toInt()
        const val PIN = 0xFF0E7A55.toInt()
    }
}
