package com.aether.feature.stories.data

import com.aether.core.common.ConstantTime
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.wipe
import com.aether.core.media.profile.EncryptedBlobUploader
import com.aether.core.media.transfer.download.EncryptedChunkReader
import com.aether.core.media.transfer.download.EncryptedMediaSpec
import com.aether.core.media.transfer.download.MediaIntegrityException
import com.aether.core.sync.stories.StoryMediaPointer
import com.aether.core.sync.stories.StoryMediaTransfer
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withContext

/**
 * Story media over the `:core:media` pipeline (Phase 161): uploads use the tus + chunked AES-256-GCM format of
 * [EncryptedBlobUploader] (fresh key per object, the server sees only ciphertext); downloads go chunk by chunk through
 * the cache-first [EncryptedChunkReader] and are verified against the sender's SHA-256 in constant time before the
 * file is published.
 */
@Singleton
class MediaStoryTransfer @Inject constructor(
    private val uploader: EncryptedBlobUploader,
    private val reader: EncryptedChunkReader,
    private val dispatchers: AetherDispatchers,
) : StoryMediaTransfer {
    override suspend fun upload(file: File): StoryMediaPointer {
        val bytes = withContext(dispatchers.io) {
            if (file.length() > EncryptedBlobUploader.MAX_BYTES) throw IOException("story media exceeds the upload limit")
            file.readBytes()
        }
        try {
            val blob = uploader.upload(bytes)
            return StoryMediaPointer(blob.mediaId, blob.mediaKey, blob.plaintextSize, blob.plaintextSha256)
        } finally {
            bytes.wipe()
        }
    }

    override suspend fun download(pointer: StoryMediaPointer, target: File) = withContext(dispatchers.io) {
        val spec = EncryptedMediaSpec(pointer.mediaId, pointer.mediaKey, pointer.sizeBytes)
        val partial = File(target.path + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            partial.outputStream().use { out ->
                for (index in 0 until spec.chunkCount) {
                    val chunk = reader.read(spec, index)
                    digest.update(chunk)
                    out.write(chunk)
                    chunk.wipe()
                }
            }
            val expected = pointer.sha256
            if (expected != null && !ConstantTime.equals(digest.digest(), expected)) {
                throw MediaIntegrityException("story media digest mismatch")
            }
            if (!partial.renameTo(target)) throw IOException("cannot publish story media")
        } catch (e: IOException) {
            partial.delete()
            throw e
        }
    }
}
