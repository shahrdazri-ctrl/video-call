package com.aether.core.sync.stories

import com.aether.core.common.id.Ulid
import com.aether.core.database.model.StoryAudience
import com.aether.core.network.nqe.NetworkProfile
import com.aether.core.sync.groups.GroupNetwork
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Phase 162: ThumbHash + next-1 micro-preview on 2G/3G, full media on Wi-Fi, nothing while offline. */
@RunWith(RobolectricTestRunner::class)
class StoryPrefetchTest {
    private val net = GroupNetwork()
    private val alice = net.device("alice")
    private val bob = net.device("bob")

    private fun posts(count: Int): List<Ulid> = runBlocking {
        net.connectAll()
        val dir = Files.createTempDirectory("drafts").toFile()
        val ids = (1..count).map { n ->
            val main = File(dir, "main$n").apply { writeBytes(ByteArray(2_000 + n) { n.toByte() }) }
            val preview = File(dir, "preview$n").apply { writeBytes(ByteArray(100 + n) { n.toByte() }) }
            val media = StoryDraftMedia(main, preview, "image/webp", 9, 16, byteArrayOf(1))
            alice.stories.post(StoryDraft(StoryAudience.ALL_CONTACTS, media = media))
        }
        net.deliverAll()
        net.media.downloads.clear()
        ids
    }

    private fun prefetcher(profile: NetworkProfile) =
        StoryPrefetcher(bob.stories, kotlinx.coroutines.flow.MutableStateFlow(profile))

    private fun local(id: Ulid) = runBlocking { requireNotNull(bob.db.storyDao().get(id)) }

    @Test
    fun `2G viewer gets the current story preview-first and only the next story's micro-preview`() = runBlocking<Unit> {
        val ids = posts(3)
        assertEquals(2, prefetcher(NetworkProfile.SURVIVAL_2G).prefetchAround(ids, 0))
        assertNotNull(local(ids[0]).previewLocalPath)
        assertNotNull(local(ids[0]).localPath)
        assertNotNull(local(ids[1]).previewLocalPath)
        assertNull(local(ids[1]).localPath)
        assertNull(local(ids[2]).previewLocalPath)
        assertEquals(3, net.media.downloads.size)

        // Moving on fetches nothing twice.
        prefetcher(NetworkProfile.CONSTRAINED_3G).prefetchAround(ids, 1)
        assertEquals(5, net.media.downloads.size)
        assertNull(local(ids[2]).localPath)
    }

    @Test
    fun `background prefetch fetches nothing on 2G, previews on 4G and full media on Wi-Fi`() = runBlocking<Unit> {
        val ids = posts(4)
        assertEquals(0, prefetcher(NetworkProfile.SURVIVAL_2G).prefetchBackground())
        assertEquals(0, prefetcher(NetworkProfile.OFFLINE).prefetchBackground())
        assertTrue(net.media.downloads.isEmpty())

        assertEquals(3, prefetcher(NetworkProfile.STANDARD_4G).prefetchBackground())
        assertNull(local(ids[3]).previewLocalPath)
        assertNull(local(ids[0]).localPath)

        assertEquals(4, prefetcher(NetworkProfile.UNLIMITED_WIFI).prefetchBackground())
        ids.forEach { assertNotNull(local(it).localPath) }
        // Fully downloaded stories leave the queue.
        assertEquals(0, prefetcher(NetworkProfile.UNLIMITED_WIFI).prefetchBackground())
    }

    @Test
    fun `offline viewer fetches nothing and keeps the ThumbHash placeholder`() = runBlocking<Unit> {
        val ids = posts(1)
        assertEquals(0, prefetcher(NetworkProfile.OFFLINE).prefetchAround(ids, 0))
        assertTrue(net.media.downloads.isEmpty())
        assertNotNull(local(ids[0]).thumbHash)
    }
}
