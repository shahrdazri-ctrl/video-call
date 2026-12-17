package com.aether.core.media.profile

import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.crypto.media.MediaManifest
import com.aether.core.media.testing.FakeMediaServer
import com.aether.core.media.transfer.MediaChunking
import com.aether.core.media.transfer.tus.TusClient
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class EncryptedBlobUploaderTest {
    private val server = FakeMediaServer().start()
    private val uploader = EncryptedBlobUploader(TusClient(server.api()), SingleAetherDispatchers(Dispatchers.IO))

    @AfterEach
    fun tearDown() = server.close()

    @Test
    fun `a two-chunk avatar is stored as ciphertext that decrypts with the returned key`() = runBlocking {
        val avatar = Random(7).nextBytes(MediaChunking.PLAINTEXT_CHUNK + 1_000)
        val blob = uploader.upload(avatar)
        assertEquals(2, blob.chunkHashes.size)
        val stored = server.uploads.getValue(blob.mediaId).data.snapshot().toByteArray()
        assertEquals(MediaChunking.ciphertextLength(avatar.size.toLong()), stored.size.toLong())
        assertFalse(stored.toList().windowed(32).contains(avatar.copyOfRange(0, 32).toList()))
        val manifest = MediaManifest(avatar.size.toLong(), MediaChunking.PLAINTEXT_CHUNK, blob.chunkHashes)
        val out = ByteArrayOutputStream()
        MediaChunking.cipher().decryptStream(blob.mediaKey, manifest, { i ->
            stored.copyOfRange((i * MediaChunking.WIRE_CHUNK).toInt(), minOf(stored.size, ((i + 1) * MediaChunking.WIRE_CHUNK).toInt()))
        }, out)
        assertArrayEquals(avatar, out.toByteArray())
        assertFalse(blob.toString().contains(blob.mediaKey.contentToString()))
    }

    @Test
    fun `oversized blobs are refused before anything is sent`() {
        assertThrows<IllegalArgumentException> { runBlocking { uploader.upload(ByteArray(EncryptedBlobUploader.MAX_BYTES + 1)) } }
        assertEquals(0, server.uploads.size)
    }
}
