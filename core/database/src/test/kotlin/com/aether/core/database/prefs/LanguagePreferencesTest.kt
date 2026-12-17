package com.aether.core.database.prefs

import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class LanguagePreferencesTest {
    @TempDir
    lateinit var dir: File

    @Test
    fun `tags resolve by language subtag`() {
        assertEquals(AppLanguage.Spanish, AppLanguage.fromTag("es-MX"))
        assertEquals(AppLanguage.Arabic, AppLanguage.fromTag("ar_EG"))
        assertEquals(AppLanguage.French, AppLanguage.fromTag("FR"))
        assertNull(AppLanguage.fromTag("de"))
        assertNull(AppLanguage.fromTag(null))
        assertTrue(AppLanguage.Arabic.isRtl)
    }

    @Test
    fun `unsupported stored tags fall back to the system language`() = runTest {
        val repo = LanguagePreferencesRepository(
            JsonPreferencesStore.create(
                file = { File(dir, "l.json") },
                serializer = LanguagePreferences.serializer(),
                defaultValue = LanguagePreferencesRepository.DEFAULT,
                scope = backgroundScope,
                tag = "t",
                sanitize = LanguagePreferencesRepository.sanitize,
            ),
        )
        assertNull(repo.language.first())
        repo.setLanguage(AppLanguage.Hindi)
        assertEquals("hi", repo.preferences.first().appLanguageTag)
        assertEquals(LanguagePreferences(null), LanguagePreferences("xx-YY").sanitized())
        repo.setLanguage(null)
        assertNull(repo.language.first())
    }
}
