package com.aether.core.database.prefs

import app.cash.turbine.test
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ChatAppearanceRepositoryTest {
    @TempDir
    lateinit var dir: File

    private fun repo(scope: kotlinx.coroutines.CoroutineScope) = ChatAppearanceRepository(
        JsonPreferencesStore.create(
            file = { File(dir, "appearance.json") },
            serializer = ChatAppearanceStore.serializer(),
            defaultValue = ChatAppearanceRepository.DEFAULT,
            scope = scope,
            tag = ChatAppearanceRepository.TAG,
            sanitize = ChatAppearanceRepository.sanitize,
        ),
    )

    @Test
    fun `overrides are stored per chat and reset removes the entry`() = runTest {
        val repo = repo(backgroundScope)
        repo.setPalette("c1", "BotanicalDusk")
        repo.setOutgoingGradient("c1", BubbleGradient(0xFF112233.toInt(), 0xFF445566.toInt()))
        repo.setWallpaper("c2", "Aurora")
        assertEquals(
            ChatAppearance("BotanicalDusk", BubbleGradient(0xFF112233.toInt(), 0xFF445566.toInt()), null),
            repo.observe("c1").first(),
        )
        assertEquals("Aurora", repo.observe("c2").first().wallpaperKey)
        repo.reset("c1")
        assertTrue(repo.observe("c1").first().isDefault)
        assertEquals(setOf("c2"), repo.all.first().keys)
    }

    @Test
    fun `observe only emits on changes of that chat`() = runTest {
        val repo = repo(backgroundScope)
        repo.observe("a").test {
            assertTrue(awaitItem().isDefault)
            repo.setWallpaper("b", "Ember")
            repo.setWallpaper("a", "Lagoon")
            assertEquals("Lagoon", awaitItem().wallpaperKey)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `retainOnly drops deleted chats`() = runTest {
        val repo = repo(backgroundScope)
        repo.setWallpaper("keep", "Ember")
        repo.setWallpaper("gone", "Ember")
        repo.retainOnly(setOf("keep"))
        assertEquals(setOf("keep"), repo.all.first().keys)
    }
}
