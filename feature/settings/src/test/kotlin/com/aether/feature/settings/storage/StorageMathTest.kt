package com.aether.feature.settings.storage

import com.aether.core.database.model.BandwidthCategory
import com.aether.core.database.relation.BandwidthCategoryTotal
import java.io.File
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class StorageMathTest {
    @Test
    fun `slices keep the five largest chats and fold the rest`() {
        val chats = (1..8).map { ChatStorageUi("c$it", "Chat $it", bytes = it * 100L, files = it) }
        val slices = StorageMath.slices(chats)
        assertEquals(6, slices.size)
        assertEquals(listOf("c8", "c7", "c6", "c5", "c4", null), slices.map { it.chatId })
        assertEquals(600L, slices.last().bytes)
        assertEquals(1f, slices.sumOf { it.fraction.toDouble() }.toFloat(), 1e-4f)
    }

    @Test
    fun `no slices when nothing is stored`() {
        assertTrue(StorageMath.slices(emptyList()).isEmpty())
        assertTrue(StorageMath.slices(listOf(ChatStorageUi("a", null, 0, 0))).isEmpty())
    }

    @Test
    fun `savings group categories by codec and never go negative`() {
        val totals = listOf(
            BandwidthCategoryTotal(BandwidthCategory.MESSAGES, bytesWire = 40, bytesRaw = 100),
            BandwidthCategoryTotal(BandwidthCategory.SYNC, bytesWire = 10, bytesRaw = 20),
            BandwidthCategoryTotal(BandwidthCategory.MEDIA, bytesWire = 500, bytesRaw = 400),
            BandwidthCategoryTotal(BandwidthCategory.VOICE_CALLS, bytesWire = 25, bytesRaw = 100),
            BandwidthCategoryTotal(BandwidthCategory.UNKNOWN, bytesWire = 1, bytesRaw = 1_000),
        )
        val savings = StorageMath.savings(totals)
        assertEquals(SavingsCodec.entries, savings.map { it.codec })
        val zstd = savings[0]
        assertEquals(120L, zstd.rawBytes)
        assertEquals(70L, zstd.savedBytes)
        assertEquals(0L, savings[1].savedBytes)
        assertEquals(0.75f, savings[2].ratio, 1e-6f)
        assertNull(SavingsCodec.of(BandwidthCategory.UNKNOWN))
    }

    @Test
    fun `period start counts today`() {
        val day = 20_000L
        val now = day * 86_400_000L + 5_000L
        assertEquals(day, StorageMath.fromDay(now, SavingsPeriod.Week) + 6)
        assertEquals(day - 29, StorageMath.fromDay(now, SavingsPeriod.Month))
    }

    @Test
    fun `path guard only allows files strictly inside app roots`(@TempDir tmp: Path) {
        val root = File(tmp.toFile(), "files").apply { mkdirs() }
        val inside = File(root, "media/a.jpg")
        val escape = File(root, "../outside.jpg")
        assertTrue(PathGuard.isInside(inside, listOf(root)))
        assertFalse(PathGuard.isInside(escape, listOf(root)))
        assertFalse(PathGuard.isInside(root, listOf(root)))
        assertFalse(PathGuard.isInside(File("/etc/passwd"), listOf(root)))
    }

    @Test
    fun `freed space adds up`() {
        assertEquals(FreedSpace(30, 3), FreedSpace(10, 1) + FreedSpace(20, 2))
    }
}
