package com.aether.core.media.autodownload

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.aether.core.media.cache.CacheCap
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Persisted media preferences: the auto-download matrix and the cache cap. */
data class MediaSettings(val matrix: AutoDownloadMatrix = AutoDownloadMatrix.DEFAULT, val cacheCap: CacheCap = CacheCap.GB_2)

@Singleton
class MediaSettingsRepository internal constructor(private val store: DataStore<Preferences>) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        PreferenceDataStoreFactory.create { File(context.filesDir, "datastore/media_settings.preferences_pb") },
    )

    val settings: Flow<MediaSettings> = store.data.map(::decode)

    suspend fun current(): MediaSettings = settings.first()

    suspend fun setAutoDownload(network: AutoDownloadNetwork, category: AutoDownloadCategory, enabled: Boolean) {
        store.edit { prefs ->
            val matrix = decode(prefs).matrix.with(network, category, enabled)
            prefs[keyFor(network)] = matrix.enabled[network].orEmpty().map { it.name }.toSet()
        }
    }

    suspend fun setMaxDocumentBytes(bytes: Long) {
        store.edit { it[MAX_DOC] = bytes.coerceAtLeast(0) }
    }

    suspend fun setCacheCap(cap: CacheCap) {
        store.edit { it[CACHE_CAP] = cap.name }
    }

    private fun decode(prefs: Preferences): MediaSettings {
        val enabled = AutoDownloadNetwork.entries.associateWith { network ->
            prefs[keyFor(network)]?.mapNotNull { name -> AutoDownloadCategory.entries.firstOrNull { it.name == name } }?.toSet()
                ?: AutoDownloadMatrix.DEFAULT.enabled[network].orEmpty()
        }
        val matrix = AutoDownloadMatrix(enabled, prefs[MAX_DOC] ?: AutoDownloadMatrix.DEFAULT_MAX_DOCUMENT_BYTES)
        val cap = prefs[CACHE_CAP]?.let { name -> CacheCap.entries.firstOrNull { it.name == name } } ?: CacheCap.GB_2
        return MediaSettings(matrix, cap)
    }

    private companion object {
        val MAX_DOC = longPreferencesKey("auto_download_max_document_bytes")
        val CACHE_CAP = stringPreferencesKey("cache_cap")

        fun keyFor(network: AutoDownloadNetwork) = stringSetPreferencesKey("auto_download_${network.name.lowercase()}")
    }
}
