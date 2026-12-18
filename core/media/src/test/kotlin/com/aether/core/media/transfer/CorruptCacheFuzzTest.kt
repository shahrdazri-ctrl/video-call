package com.aether.core.media.transfer

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import com.aether.core.common.id.Ulid
import com.aether.core.common.time.FakeClock
import com.aether.core.media.storage.MediaWorkspace
import com.aether.core.media.testing.FakeMediaServer
import com.aether.core.media.testing.MediaDbFixture
import com.aether.core.media.testing.TestDispatchers
import com.aether.core.media.transfer.download.EncryptedChunkDataSource
import com.aether.core.media.transfer.download.EncryptedChunkReader
import com.aether.core.media.transfer.download.EncryptedChunkStore
import com.aether.core.media.transfer.download.EncryptedMediaUris
import com.aether.core.media.transfer.download.RangeChunkFetcher
import com.aether.core.media.transfer.download.RoomEncryptedMediaResolver
import com.aether.core.media.transfer.tus.TusClient
import com.aether.core.media.transfer.upload.ResumableMediaUploader
import com.aether.core.media.transfer.upload.UploadSessionStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Phase 188: corrupted cache files. Every on-disk cache the transfer layer trusts across process deaths is mangled the
 * ways a crash, a full disk or bit rot leave it — flipped bits, truncation, empty files, trailing garbage, another
 * chunk's bytes, abandoned `.part` files, unparseable or foreign upload-session URLs — and the transfer must still
 * produce the exact plaintext (or a completed upload), discarding what it cannot authenticate.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CorruptCacheFuzzTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: FakeMediaServer
    private lateinit var fixture: MediaDbFixture
    private lateinit var workspace: MediaWorkspace
    private val clock = FakeClock()

    @Before
    fun setUp() {
        server = FakeMediaServer().start()
        fixture = MediaDbFixture(clock)
        workspace = MediaWorkspace(tmp.newFolder("files"), tmp.newFolder("cache"))
    }

    @After
    fun tearDown() {
        fixture.close()
        server.close()
    }

    @Test
    fun corruptedChunkCacheEntriesAreDiscardedAndRefetched() = runTest {
        val plaintext = ByteArray(CHUNKS * MediaChunking.PLAINTEXT_CHUNK + TAIL).also { Random(SEED).nextBytes(it) }
        val (attachmentId, mediaId) = upload(plaintext)
        val uri = EncryptedMediaUris.forAttachment(attachmentId)
        assertArrayEquals(plaintext, readAll(uri))
        val chunkDir = File(workspace.chunkCacheDir, mediaId)
        val pristine = chunkFiles(chunkDir).associate { it.name to it.readBytes() }
        assertEquals(CHUNKS + 1, pristine.size)

        val random = Random(SEED)
        repeat(ROUNDS) { round ->
            val mutated = chunkFiles(chunkDir).filter { random.nextInt(2) == 0 }
            mutated.forEach { mutate(it, pristine, random) }
            File(chunkDir, "${random.nextInt(CHUNKS)}.part").writeBytes(ByteArray(random.nextInt(PART_BYTES)).also(random::nextBytes))
            val before = server.rangeRequests.size

            assertArrayEquals("round $round", plaintext, readAll(uri))
            assertTrue("round $round refetched more than the mutated chunks", server.rangeRequests.size - before <= mutated.size)
            // The cache now holds authentic chunks only: a second read needs no network at all.
            val afterRepair = server.rangeRequests.size
            assertArrayEquals(plaintext, readAll(uri))
            assertEquals("round $round left a corrupt chunk in the cache", afterRepair, server.rangeRequests.size)
        }
    }

    @Test
    fun corruptedUploadSessionFilesRestartTheUploadInsteadOfFailingForever() = runTest {
        val random = Random(SEED)
        val base = server.api().baseUrl.trimEnd('/')
        val corruptions = listOf(
            "",
            "\u0000\u0001garbage\u00ff",
            String(ByteArray(SESSION_BYTES).also(random::nextBytes), Charsets.ISO_8859_1),
            "not a url",
            "$base/v1/media/upl",
            "$base/v1/media/uploads/",
            "$base/v1/media/uploads/01UNKNOWNUPLOAD0000000000",
            "https://elsewhere.invalid/v1/media/uploads/01UNKNOWNUPLOAD0000000000",
        )
        corruptions.forEachIndexed { i, session ->
            val plaintext = ByteArray(2 * MediaChunking.PLAINTEXT_CHUNK + i).also(random::nextBytes)
            val source = tmp.newFile().apply { writeBytes(plaintext) }
            val id = fixture.newOutgoingAttachment(source)
            File(workspace.uploadSessionsDir, id.toString()).writeText(session)

            val uploaded = uploader().upload(id)

            val stored = server.uploads.getValue(uploaded.mediaId).data.size
            assertEquals("corruption #$i", MediaChunking.ciphertextLength(plaintext.size.toLong()), stored)
            assertArrayEquals("corruption #$i", plaintext, readAll(EncryptedMediaUris.forAttachment(id)))
        }
    }

    private suspend fun upload(plaintext: ByteArray): Pair<Ulid, String> {
        val file = tmp.newFile().apply { writeBytes(plaintext) }
        val id = fixture.newOutgoingAttachment(file)
        return id to uploader().upload(id).mediaId
    }

    private fun uploader() = ResumableMediaUploader(
        fixture.db.attachmentDao(),
        TusClient(server.api()),
        UploadSessionStore(workspace),
        clock,
        TestDispatchers(),
    )

    private fun chunkFiles(dir: File): List<File> =
        dir.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(".part") }.sortedBy { it.name.toInt() }

    private fun mutate(file: File, pristine: Map<String, ByteArray>, random: Random) {
        val bytes = pristine.getValue(file.name)
        val corrupted = when (random.nextInt(MUTATIONS)) {
            0 -> bytes.copyOf().also { val p = random.nextInt(it.size); it[p] = (it[p].toInt() xor (1 shl random.nextInt(8))).toByte() }
            1 -> bytes.copyOf(random.nextInt(bytes.size))
            2 -> ByteArray(0)
            3 -> bytes + ByteArray(1 + random.nextInt(GARBAGE_BYTES)).also(random::nextBytes)
            4 -> pristine.values.first { !it.contentEquals(bytes) }
            else -> ByteArray(bytes.size).also(random::nextBytes)
        }
        file.writeBytes(corrupted)
    }

    private fun readAll(uri: Uri): ByteArray {
        val reader = EncryptedChunkReader(RangeChunkFetcher(server.api(), TusClient(server.api()), clock), EncryptedChunkStore(workspace))
        val ds = EncryptedChunkDataSource(RoomEncryptedMediaResolver(fixture.db.attachmentDao()), reader)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(BUFFER)
        ds.open(DataSpec(uri))
        while (true) {
            val n = ds.read(buf, 0, buf.size)
            if (n == C.RESULT_END_OF_INPUT) break
            out.write(buf, 0, n)
        }
        ds.close()
        return out.toByteArray()
    }

    private companion object {
        const val SEED = 188L
        const val CHUNKS = 5
        const val TAIL = 777
        const val ROUNDS = 30
        const val MUTATIONS = 6
        const val PART_BYTES = 4_096
        const val GARBAGE_BYTES = 64
        const val SESSION_BYTES = 48
        const val BUFFER = 16_384
    }
}
