package com.aether.feature.chat.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aether.core.network.nqe.NetworkProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

/** The double-tap reaction (Phase 094), configurable from the emoji picker, plus recently used emoji. */
interface QuickReactionStore {
    val quickReaction: Flow<String>

    /** Most recently used reaction/composer emoji, newest first (at most [MAX_RECENTS]). */
    val recents: Flow<List<String>>

    suspend fun setQuickReaction(emoji: String)

    suspend fun recordUse(emoji: String)

    companion object {
        const val DEFAULT = "\u2764\uFE0F"
        const val MAX_RECENTS = 24

        /** Pure recents update: [emoji] moves to the front, duplicates removed, capped. */
        fun pushRecent(
            current: List<String>,
            emoji: String,
        ): List<String> = (listOf(emoji) + current.filter { it != emoji }).take(MAX_RECENTS)
    }
}

/** Current network profile for the offline pill and queued ticks. */
fun interface NetworkStatus {
    fun profile(): StateFlow<NetworkProfile>
}

private val Context.chatPreferences: DataStore<Preferences> by preferencesDataStore(name = "aether_chat_preferences")

@Singleton
class DataStoreQuickReactionStore @Inject constructor(@ApplicationContext private val context: Context) : QuickReactionStore {
    private val key = stringPreferencesKey("quick_reaction")
    private val recentsKey = stringPreferencesKey("recent_emoji")

    override val quickReaction: Flow<String> = context.chatPreferences.data.map { it[key] ?: QuickReactionStore.DEFAULT }

    override val recents: Flow<List<String>> = context.chatPreferences.data.map { prefs ->
        prefs[recentsKey]?.split(SEPARATOR)?.filter { it.isNotEmpty() }.orEmpty()
    }

    override suspend fun setQuickReaction(emoji: String) {
        context.chatPreferences.edit { it[key] = emoji }
    }

    override suspend fun recordUse(emoji: String) {
        context.chatPreferences.edit { prefs ->
            val current = prefs[recentsKey]?.split(SEPARATOR)?.filter { it.isNotEmpty() }.orEmpty()
            prefs[recentsKey] = QuickReactionStore.pushRecent(current, emoji).joinToString(SEPARATOR)
        }
    }

    private companion object {
        const val SEPARATOR = "\u001F"
    }
}
