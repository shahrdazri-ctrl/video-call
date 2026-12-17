package com.aether.core.designsystem.placeholder

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Immutable, content-compared ThumbHash payload for use in `@Immutable` UI models. */
@Immutable
class ThumbHashBytes(bytes: ByteArray) {
    private val data: ByteArray = bytes.copyOf()

    fun copyBytes(): ByteArray = data.copyOf()

    internal val raw: ByteArray get() = data

    override fun equals(other: Any?): Boolean = other is ThumbHashBytes && other.data.contentEquals(data)

    override fun hashCode(): Int = data.contentHashCode()
}

/**
 * Decodes ThumbHashes into [ImageBitmap]s on [dispatcher] (never the main thread) and keeps an LRU of the results,
 * so scrolling back over media placeholders is a synchronous cache hit with no flicker.
 */
class ThumbHashRenderer(
    private val dispatcher: CoroutineDispatcher,
    maxEntries: Int = DEFAULT_CACHE_ENTRIES,
) {
    private val cache = LruCache<ThumbHashBytes, ImageBitmap>(maxEntries)

    fun cached(hash: ThumbHashBytes): ImageBitmap? = cache.get(hash)

    suspend fun render(hash: ThumbHashBytes): ImageBitmap = cached(hash) ?: withContext(dispatcher) {
        val image = ThumbHash.decode(hash.raw)
        Bitmap.createBitmap(image.toArgb(), image.width, image.height, Bitmap.Config.ARGB_8888)
            .asImageBitmap()
            .also { it.prepareToDraw() }
    }.also { cache.put(hash, it) }

    fun evictAll() = cache.evictAll()

    companion object {
        const val DEFAULT_CACHE_ENTRIES = 256
    }
}

val LocalThumbHashRenderer = staticCompositionLocalOf { ThumbHashRenderer(Dispatchers.Default) }

/**
 * Blurred placeholder decoded from a ~25-byte ThumbHash. Paints the hash's average color synchronously, then the
 * decoded image once ready (instantly on cache hits). Malformed hashes degrade to the average-color/[fallback].
 */
@Composable
fun ThumbHashImage(
    hash: ThumbHashBytes,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    contentDescription: String? = null,
    fallback: Color = Color.Transparent,
    renderer: ThumbHashRenderer = LocalThumbHashRenderer.current,
) {
    val average = remember(hash) {
        runCatching { ThumbHash.averageColor(hash.raw) }
            .map { Color(it.r, it.g, it.b, it.a) }
            .getOrDefault(fallback)
    }
    val bitmap by produceState(initialValue = renderer.cached(hash), hash, renderer) {
        if (value == null) value = runCatching { renderer.render(hash) }.getOrNull()
    }
    val image = bitmap
    if (image == null) {
        Canvas(modifier) { drawRect(average) }
    } else {
        Image(
            bitmap = image,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
            filterQuality = FilterQuality.Low,
        )
    }
}
