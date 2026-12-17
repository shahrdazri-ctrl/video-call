package com.aether.core.crypto.media

import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.primitives.Sha
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ChunkedMediaCipherTest {
    private val cipher = ChunkedMediaCipher()
    private val key = cipher.generateMediaKey()
    private val data = Random(1).nextBytes(64 * 1024 * 5 + 1234)

    private fun encryptAll(): Pair<MediaManifest, Map<Long, ByteArray>> {
        val chunks = mutableMapOf<Long, ByteArray>()
        val manifest = cipher.encryptStream(key, ByteArrayInputStream(data), data.size.toLong()) { chunks[it.index] = it.ciphertext }
        return manifest to chunks
    }

    @Test
    fun `64KB chunks round trip through streaming`() {
        val (manifest, chunks) = encryptAll()
        assertEquals(6, manifest.totalChunks)
        assertEquals(64 * 1024 + 16, chunks[0]!!.size)
        chunks.forEach { (i, ct) -> assertArrayEquals(Sha.sha256(ct), manifest.chunkHashes[i.toInt()]) }
        val out = ByteArrayOutputStream()
        cipher.decryptStream(key, MediaManifest.deserialize(manifest.serialize()), { chunks.getValue(it) }, out)
        assertArrayEquals(data, out.toByteArray())
    }

    @Test
    fun `chunks encrypt and decrypt out of order independently`() {
        val total = cipher.chunkCount(data.size.toLong())
        val order = (0 until total).shuffled(Random(3))
        val encrypted = order.associateWith { i ->
            val from = (i * cipher.chunkSize).toInt()
            cipher.encryptChunk(key, i, total, data.copyOfRange(from, minOf(data.size, from + cipher.chunkSize))).ciphertext
        }
        val reassembled = ByteArray(data.size)
        order.reversed().forEach { i ->
            cipher.decryptChunk(key, i, total, encrypted.getValue(i)).copyInto(reassembled, (i * cipher.chunkSize).toInt())
        }
        assertArrayEquals(data, reassembled)
        // Deterministic per (key, index): the same chunk re-encrypts identically (resumable upload).
        val again = cipher.encryptChunk(key, 0, total, data.copyOfRange(0, cipher.chunkSize)).ciphertext
        assertArrayEquals(encrypted.getValue(0), again)
    }

    @Test
    fun `seekable range decrypt touches only covering chunks`() {
        val (manifest, chunks) = encryptAll()
        val fetched = mutableListOf<Long>()
        val range = cipher.decryptRange(key, manifest, 70_000, 100_000) { fetched += it; chunks.getValue(it) }
        assertArrayEquals(data.copyOfRange(70_000, 170_000), range)
        assertEquals(listOf(1L, 2L), fetched)
    }

    @Test
    fun `swapped, truncated, tampered or wrong-key chunks are rejected`() {
        val (manifest, chunks) = encryptAll()
        assertThrows<InvalidMessageException> { cipher.decryptChunk(key, 1, manifest.totalChunks, chunks.getValue(2)) }
        assertThrows<InvalidMessageException> { cipher.decryptChunk(key, 0, manifest.totalChunks - 1, chunks.getValue(0)) }
        val tampered = chunks.getValue(3).copyOf().also { it[5] = (it[5].toInt() xor 1).toByte() }
        assertThrows<InvalidMessageException> { cipher.decryptChunk(key, 3, manifest.totalChunks, tampered) }
        assertThrows<InvalidMessageException> {
            cipher.decryptChunk(key, 3, manifest.totalChunks, chunks.getValue(3), expectedSha256 = Sha.sha256(tampered))
        }
        val wrongKey = cipher.generateMediaKey()
        assertThrows<InvalidMessageException> { cipher.decryptChunk(wrongKey, 0, manifest.totalChunks, chunks.getValue(0)) }
        val truncatedOut = ByteArrayOutputStream()
        val truncated = MediaManifest(manifest.plaintextLength, manifest.chunkSize, manifest.chunkHashes.dropLast(1))
        assertThrows<InvalidMessageException> { cipher.decryptStream(key, truncated, { chunks.getValue(it) }, truncatedOut) }
    }

    @Test
    fun `empty media and ciphertext never contains plaintext`() {
        val chunks = mutableListOf<EncryptedChunk>()
        val manifest = cipher.encryptStream(key, ByteArrayInputStream(ByteArray(0)), 0) { chunks += it }
        assertEquals(1, manifest.totalChunks)
        val out = ByteArrayOutputStream()
        cipher.decryptStream(key, manifest, { chunks[0].ciphertext }, out)
        assertEquals(0, out.size())
        val marker = "SECRET-MEDIA-MARKER".toByteArray()
        val ct = cipher.encryptChunk(key, 0, 1, marker).ciphertext
        assertFalse(String(ct, Charsets.ISO_8859_1).contains("SECRET"))
    }
}
