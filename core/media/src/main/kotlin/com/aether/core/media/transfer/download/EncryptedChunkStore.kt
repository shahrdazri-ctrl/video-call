package com.aether.core.media.transfer.download

import com.aether.core.media.storage.MediaWorkspace
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * On-disk cache of downloaded *ciphertext* chunks (`cache/media/chunks/<mediaId>/<index>`). Chunks stay encrypted at
 * rest and are authenticated by AES-GCM on every read, so a corrupted or tampered cache entry is detected and
 * re-fetched. Access refreshes the file's mtime, which the LRU [com.aether.core.media.cache.MediaCacheManager] uses.
 */
@Singleton
class EncryptedChunkStore @Inject constructor(private val workspace: MediaWorkspace) {
    fun get(mediaId: String, index: Long): ByteArray? {
        val f = file(mediaId, index)
        if (!f.isFile) return null
        f.setLastModified(System.currentTimeMillis())
        return f.readBytes()
    }

    fun put(mediaId: String, index: Long, ciphertext: ByteArray) {
        val target = file(mediaId, index)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".part")
        tmp.writeBytes(ciphertext)
        if (!tmp.renameTo(target)) {
            tmp.delete()
        }
    }

    fun remove(mediaId: String, index: Long) {
        file(mediaId, index).delete()
    }

    fun has(mediaId: String, index: Long): Boolean = file(mediaId, index).isFile

    fun evict(mediaId: String) {
        File(workspace.chunkCacheDir, safe(mediaId)).deleteRecursively()
    }

    private fun file(mediaId: String, index: Long) = File(File(workspace.chunkCacheDir, safe(mediaId)), index.toString())

    private fun safe(mediaId: String): String {
        require(mediaId.isNotEmpty() && mediaId.all { it.isLetterOrDigit() }) { "bad media id" }
        return mediaId
    }
}
