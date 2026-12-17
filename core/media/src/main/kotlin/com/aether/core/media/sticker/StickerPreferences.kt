package com.aether.core.media.sticker

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Recently sent stickers (most recent first, capped) and favourites, persisted locally only. */
@Singleton
class StickerPreferences internal constructor(private val store: DataStore<Preferences>) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        PreferenceDataStoreFactory.create { File(context.filesDir, "datastore/stickers.preferences_pb") },
    )

    val recents: Flow<List<String>> = store.data.map { decodeRecents(it[RECENTS]) }
    val favorites: Flow<Set<String>> = store.data.map { it[FAVORITES].orEmpty() }

    suspend fun recordSent(stickerId: String) {
        store.edit { it[RECENTS] = encodeRecents(pushRecent(decodeRecents(it[RECENTS]), stickerId)) }
    }

    suspend fun toggleFavorite(stickerId: String) {
        store.edit { prefs ->
            val current = prefs[FAVORITES].orEmpty()
            prefs[FAVORITES] = if (stickerId in current) current - stickerId else current + stickerId
        }
    }

    /** Drops ids whose pack was deleted. */
    suspend fun prune(existing: Set<String>) {
        store.edit { prefs ->
            prefs[RECENTS] = encodeRecents(decodeRecents(prefs[RECENTS]).filter { it in existing })
            prefs[FAVORITES] = prefs[FAVORITES].orEmpty().filterTo(mutableSetOf()) { it in existing }
        }
    }

    internal companion object {
        const val MAX_RECENTS = 30
        private val RECENTS = stringPreferencesKey("recents")
        private val FAVORITES = stringSetPreferencesKey("favorites")
        private const val SEPARATOR = "\n"

        fun pushRecent(current: List<String>, id: String): List<String> = (listOf(id) + current.filter { it != id }).take(MAX_RECENTS)

        private fun decodeRecents(raw: String?): List<String> = raw?.split(SEPARATOR)?.filter { it.isNotEmpty() }.orEmpty()

        private fun encodeRecents(ids: List<String>): String = ids.joinToString(SEPARATOR)
    }
}
