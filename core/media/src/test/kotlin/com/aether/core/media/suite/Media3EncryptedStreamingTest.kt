package com.aether.core.media.suite

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.wav.WavExtractor
import com.aether.core.common.time.FakeClock
import com.aether.core.media.playback.AetherMediaDataSource
import com.aether.core.media.storage.MediaWorkspace
import com.aether.core.media.testing.FakeMediaServer
import com.aether.core.media.testing.MediaDbFixture
import com.aether.core.media.testing.TestDispatchers
import com.aether.core.media.transfer.MediaChunking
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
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
 * Phase 139 — Media3 encrypted streaming: a WAV voice clip is uploaded through the real 64 KB-chunk E2EE uploader to
 * the fake tus server, then demuxed by Media3's own extractor reading through [AetherMediaDataSource] →
 * [EncryptedChunkDataSource] (range fetch + per-chunk AES-GCM). Samples must come out bit-exact, and a seek must
 * fetch only the chunks from the seek point onward.
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Media3EncryptedStreamingTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: FakeMediaServer
    private lateinit var fixture: MediaDbFixture
    private lateinit var workspace: MediaWorkspace
    private val clock = FakeClock()
    private lateinit var pcm: ByteArray
    private lateinit var uri: Uri

    @Before
    fun setUp() = runTest {
        server = FakeMediaServer().start()
        fixture = MediaDbFixture(clock)
        workspace = MediaWorkspace(tmp.newFolder("files"), tmp.newFolder("cache"))
        pcm = sine(seconds = 10)
        val file = tmp.newFile("voice.wav").apply { writeBytes(wav(pcm)) }
        val id = fixture.newOutgoingAttachment(file)
        val uploader = ResumableMediaUploader(
            fixture.db.attachmentDao(),
            TusClient(server.api()),
            UploadSessionStore(workspace),
            clock,
            TestDispatchers(),
        )
        uploader.upload(id)
        uri = EncryptedMediaUris.forAttachment(id)
    }

    @After
    fun tearDown() {
        fixture.close()
        server.close()
    }

    private fun dataSource() = AetherMediaDataSource(
        EncryptedChunkDataSource(
            RoomEncryptedMediaResolver(fixture.db.attachmentDao()),
            EncryptedChunkReader(RangeChunkFetcher(server.api(), TusClient(server.api()), clock), EncryptedChunkStore(workspace)),
        ),
        FileDataSource(),
    )

    @Test
    fun extractorDemuxesEncryptedStreamBitExact() {
        val output = CollectingOutput()
        val extractor = WavExtractor()
        extractor.init(output)
        drain(extractor, dataSource(), 0, output)
        assertEquals(1, output.formats.size)
        assertEquals(SAMPLE_RATE, output.formats.single().sampleRate)
        assertArrayEquals(pcm, output.samples.toByteArray())
        val seekMap = checkNotNull(output.seekMap)
        assertTrue(seekMap.isSeekable)
        assertEquals(10_000_000L, seekMap.durationUs)
        val chunks = MediaChunking.chunkCount(HEADER + pcm.size.toLong())
        assertEquals(chunks.toInt(), server.rangeRequests.size)
    }

    @Test
    fun seekStreamsOnlyFromTheSeekPoint() {
        val probe = CollectingOutput()
        val extractor = WavExtractor()
        extractor.init(probe)
        // Read just the header to obtain the seek map.
        val ds = dataSource()
        val length = ds.open(DataSpec(uri))
        val input = DefaultExtractorInput(ds, 0, length)
        val holder = PositionHolder()
        while (probe.seekMap == null) extractor.read(input, holder)
        ds.close()
        server.rangeRequests.clear()

        val targetUs = 7_000_000L
        val point = checkNotNull(probe.seekMap).getSeekPoints(targetUs).first
        extractor.seek(point.position, point.timeUs)
        val output = CollectingOutput()
        probe.forwardTo(output)
        drain(extractor, dataSource(), point.position, output)
        val pcmOffset = (point.position - HEADER).toInt()
        assertArrayEquals(pcm.copyOfRange(pcmOffset, pcm.size), output.samples.toByteArray())
        val firstChunk = point.position / MediaChunking.PLAINTEXT_CHUNK
        val expected = (MediaChunking.chunkCount(HEADER + pcm.size.toLong()) - firstChunk).toInt()
        assertEquals(expected, server.rangeRequests.size)
        assertEquals(
            "bytes=${firstChunk * MediaChunking.WIRE_CHUNK}-${(firstChunk + 1) * MediaChunking.WIRE_CHUNK - 1}",
            server.rangeRequests.first(),
        )
    }

    private fun drain(extractor: Extractor, ds: AetherMediaDataSource, position: Long, output: CollectingOutput) {
        val length = ds.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
        val input = DefaultExtractorInput(ds, position, if (length == C.LENGTH_UNSET.toLong()) length else position + length)
        val holder = PositionHolder()
        try {
            while (true) {
                when (extractor.read(input, holder)) {
                    Extractor.RESULT_END_OF_INPUT -> break
                    Extractor.RESULT_SEEK -> error("unexpected seek to ${holder.position}")
                    else -> Unit
                }
            }
        } finally {
            ds.close()
        }
        assertTrue(output.samples.size() > 0)
    }

    /** Minimal ExtractorOutput/TrackOutput recording formats, sample bytes and the seek map. */
    private class CollectingOutput : ExtractorOutput, TrackOutput {
        val formats = mutableListOf<Format>()
        var samples = ByteArrayOutputStream()
        var seekMap: SeekMap? = null
        private var target: CollectingOutput = this

        fun forwardTo(other: CollectingOutput) {
            target = other
            other.seekMap = seekMap
        }

        override fun track(id: Int, type: Int): TrackOutput = this

        override fun endTracks() = Unit

        override fun seekMap(seekMap: SeekMap) {
            target.seekMap = seekMap
        }

        override fun format(format: Format) {
            target.formats += format
        }

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val buf = ByteArray(length)
            val n = input.read(buf, 0, length)
            if (n == C.RESULT_END_OF_INPUT) {
                check(allowEndOfInput) { "unexpected end of input" }
                return C.RESULT_END_OF_INPUT
            }
            target.samples.write(buf, 0, n)
            return n
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            val buf = ByteArray(length)
            data.readBytes(buf, 0, length)
            target.samples.write(buf)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) = Unit
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val HEADER = 44

        fun sine(seconds: Int): ByteArray {
            val samples = SAMPLE_RATE * seconds
            val buf = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until samples) buf.putShort((sin(2 * PI * 440 * i / SAMPLE_RATE) * 12_000).toInt().toShort())
            return buf.array()
        }

        fun wav(pcm: ByteArray): ByteArray = ByteBuffer.allocate(HEADER + pcm.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + pcm.size)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(SAMPLE_RATE)
            putInt(SAMPLE_RATE * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(pcm.size)
            put(pcm)
        }.array()
    }
}
