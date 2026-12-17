package com.aether.feature.chat.emoji

import com.aether.feature.chat.data.QuickReactionStore
import java.io.File
import java.io.StringReader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EmojiCatalogTest {
    private val sample = """
        😀	SMILEYS	grinning face	face grinning smiling
        😂	SMILEYS	face with tears of joy	face funny haha joy laugh lol
        🐶	NATURE	dog face	dog face pet
        🔥	TRAVEL	fire	flame hot lit
        broken line without columns
        🦄	UNKNOWN_GROUP	unicorn	horse
    """.trimIndent()

    @Test
    fun `parse keeps well formed rows grouped by category`() {
        val catalog = EmojiCatalog.parse(StringReader(sample))
        assertEquals(4, catalog.all.size)
        assertEquals(listOf("😀", "😂"), catalog.category(EmojiCategory.SMILEYS).map { it.glyph })
        assertTrue(catalog.category(EmojiCategory.FLAGS).isEmpty())
    }

    @Test
    fun `search ranks name prefix, then word prefix, then substring`() {
        val catalog = EmojiCatalog.parse(StringReader(sample))
        assertEquals(listOf("🐶"), catalog.search("dog").map { it.glyph })
        assertEquals(listOf("😂"), catalog.search("LOL").map { it.glyph })
        assertEquals(setOf("😀", "😂", "🐶"), catalog.search("face").map { it.glyph }.toSet())
        assertEquals("😂", catalog.search("face").first().glyph)
        assertTrue(catalog.search("   ").isEmpty())
    }

    @Test
    fun `bundled unicode 15_1 asset parses completely`() {
        val file = File("src/main/assets/${EmojiCatalog.ASSET}")
        val catalog = file.reader(Charsets.UTF_8).use(EmojiCatalog::parse)
        assertTrue(catalog.all.size > 1_800, "catalog size ${catalog.all.size}")
        EmojiCategory.entries.forEach { assertTrue(catalog.category(it).isNotEmpty(), "empty $it") }
        assertEquals("😂", catalog.search("tears of joy").first().glyph)
    }

    @Test
    fun `quick bar starts with the double tap emoji then recents then classics, six distinct`() {
        val bar = QuickReactions.bar("🔥", listOf("😂", "🔥", "🎉"))
        assertEquals(listOf("🔥", "😂", "🎉"), bar.take(3))
        assertEquals(QuickReactions.SIZE, bar.size)
        assertEquals(bar.distinct(), bar)
        assertEquals(QuickReactions.DEFAULTS, QuickReactions.bar("", emptyList()))
    }

    @Test
    fun `recents move to front without duplicates and are capped`() {
        assertEquals(listOf("b", "a", "c"), QuickReactionStore.pushRecent(listOf("a", "b", "c"), "b"))
        val many = (1..40).map { it.toString() }
        val pushed = QuickReactionStore.pushRecent(many, "x")
        assertEquals(QuickReactionStore.MAX_RECENTS, pushed.size)
        assertEquals("x", pushed.first())
    }
}
