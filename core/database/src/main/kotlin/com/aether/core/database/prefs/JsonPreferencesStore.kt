package com.aether.core.database.prefs

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import com.aether.core.common.log.SafeLogger
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Shared JSON configuration: tolerant of unknown/legacy fields so new settings roll out without migrations. */
internal val PreferencesJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    coerceInputValues = true
}

/**
 * DataStore [Serializer] that stores a `@Serializable` settings model as UTF-8 JSON and passes every value through
 * [sanitize] on both read and write, so hand-edited or legacy files can never yield out-of-range values.
 */
class JsonPreferencesSerializer<T>(
    private val serializer: KSerializer<T>,
    override val defaultValue: T,
    private val sanitize: (T) -> T = { it },
) : Serializer<T> {
    override suspend fun readFrom(input: InputStream): T = try {
        sanitize(PreferencesJson.decodeFromString(serializer, input.readBytes().decodeToString()))
    } catch (e: SerializationException) {
        throw CorruptionException("Unreadable preferences", e)
    } catch (e: IllegalArgumentException) {
        throw CorruptionException("Invalid preferences", e)
    }

    override suspend fun writeTo(t: T, output: OutputStream) {
        output.write(PreferencesJson.encodeToString(serializer, sanitize(t)).encodeToByteArray())
    }
}

/**
 * Typed, crash-safe wrapper around a JSON [DataStore]: unreadable files fall back to defaults (logged without
 * content), and [data] only emits distinct, sanitized values.
 */
class JsonPreferencesStore<T>(
    private val dataStore: DataStore<T>,
    private val defaultValue: T,
    private val sanitize: (T) -> T,
    private val tag: String,
) {
    val data: Flow<T> = dataStore.data
        .catch { e ->
            if (e is IOException) {
                SafeLogger.w(tag, e) { "preferences unreadable; using defaults" }
                emit(defaultValue)
            } else {
                throw e
            }
        }
        .map(sanitize)
        .distinctUntilChanged()

    suspend fun update(transform: (T) -> T): T = dataStore.updateData { sanitize(transform(sanitize(it))) }

    companion object {
        /** Builds a store persisted at [file]; [scope] must use an I/O dispatcher and live as long as the process. */
        fun <T> create(
            file: () -> File,
            serializer: KSerializer<T>,
            defaultValue: T,
            scope: CoroutineScope,
            tag: String,
            sanitize: (T) -> T = { it },
        ): JsonPreferencesStore<T> {
            val dataStore = DataStoreFactory.create(
                serializer = JsonPreferencesSerializer(serializer, defaultValue, sanitize),
                corruptionHandler = ReplaceFileCorruptionHandler { defaultValue },
                scope = scope,
                produceFile = file,
            )
            return JsonPreferencesStore(dataStore, defaultValue, sanitize, tag)
        }

        /** Convenience for app-private files under `files/datastore/`. */
        fun <T> create(
            context: Context,
            fileName: String,
            serializer: KSerializer<T>,
            defaultValue: T,
            scope: CoroutineScope,
            tag: String,
            sanitize: (T) -> T = { it },
        ): JsonPreferencesStore<T> = create(
            file = { context.applicationContext.dataStoreFile(fileName) },
            serializer = serializer,
            defaultValue = defaultValue,
            scope = scope,
            tag = tag,
            sanitize = sanitize,
        )
    }
}
