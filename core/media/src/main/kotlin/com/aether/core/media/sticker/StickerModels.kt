package com.aether.core.media.sticker

import androidx.compose.runtime.Immutable
import java.io.File
import kotlinx.collections.immutable.ImmutableList

enum class StickerFormat(val extension: String, val mimeType: String) {
    WEBP("webp", "image/webp"),
    LOTTIE("json", "application/x-lottie+json"),
    ;

    companion object {
        fun forFile(name: String): StickerFormat? = entries.firstOrNull { name.endsWith(".${it.extension}") }
    }
}

/** One sticker; [id] is `<packId>/<fileName>` and stable across devices with the same pack. */
@Immutable
data class Sticker(val id: String, val packId: String, val emoji: String, val file: File, val format: StickerFormat)

@Immutable
data class StickerPack(
    val id: String,
    val title: String,
    val author: String,
    val stickers: ImmutableList<Sticker>,
    val isUserCreated: Boolean = false,
) {
    val cover: Sticker? get() = stickers.firstOrNull()
}

/** One GIF search hit (all URLs point at the privacy proxy, never at the GIF provider directly). */
@Immutable
data class GifResult(
    val id: String,
    val description: String,
    val previewUrl: String,
    val previewWidth: Int,
    val previewHeight: Int,
    val sendUrl: String,
    val sendMimeType: String,
    val sendBytes: Long,
)

@Immutable
data class GifPage(val results: ImmutableList<GifResult>, val next: String?)
