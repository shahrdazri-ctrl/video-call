package com.aether.feature.settings.testing

import com.aether.core.database.prefs.JsonPreferencesStore
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.KSerializer

/** Real JSON DataStores in a throwaway directory, so view-model tests exercise the production repositories. */
object TestStores {
    fun <T> store(scope: CoroutineScope, serializer: KSerializer<T>, default: T, sanitize: (T) -> T = { it }): JsonPreferencesStore<T> {
        val dir = Files.createTempDirectory("settings-test").toFile()
        return JsonPreferencesStore.create(
            file = { File(dir, "prefs.json") },
            serializer = serializer,
            defaultValue = default,
            scope = scope,
            tag = "test",
            sanitize = sanitize,
        )
    }
}
