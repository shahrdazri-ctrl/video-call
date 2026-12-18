package com.aether.core.media.sticker

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Immutable
import coil3.ImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** Everything the sticker tabs render. */
@Immutable
data class StickerLibraryState(
    val recents: ImmutableList<Sticker> = persistentListOf(),
    val favorites: ImmutableList<Sticker> = persistentListOf(),
    val packs: ImmutableList<StickerPack> = persistentListOf(),
    val favoriteIds: Set<String> = emptySet(),
)

/** Joins installed packs with recents/favourites (dropping ids whose packs are gone). */
@Singleton
class StickerLibrary @Inject constructor(
    private val store: StickerPackStore,
    private val preferences: StickerPreferences,
) {
    val state: Flow<StickerLibraryState> = combine(store.packs, preferences.recents, preferences.favorites) { packs, recents, favs ->
        val byId = packs.flatMap { it.stickers }.associateBy { it.id }
        StickerLibraryState(
            recents = recents.mapNotNull(byId::get).toImmutableList(),
            favorites = favs.mapNotNull(byId::get).toImmutableList(),
            packs = packs.toImmutableList(),
            favoriteIds = favs,
        )
    }

    suspend fun load() = store.refresh()

    suspend fun onSent(sticker: Sticker) = preferences.recordSent(sticker.id)

    suspend fun toggleFavorite(sticker: Sticker) = preferences.toggleFavorite(sticker.id)
}

/** Coil loader with animated WebP/GIF decoding for sticker and GIF grids (local files only, no network). */
@Singleton
class StickerImageLoader @Inject constructor(@ApplicationContext context: Context) {
    val loader: ImageLoader = ImageLoader.Builder(context)
        .memoryCache(null)
        .diskCache(null)
        .components {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) add(AnimatedImageDecoder.Factory()) else add(GifDecoder.Factory())
        }
        .build()
}
