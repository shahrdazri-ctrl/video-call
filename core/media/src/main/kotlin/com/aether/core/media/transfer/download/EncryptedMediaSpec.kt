package com.aether.core.media.transfer.download

import android.net.Uri
import com.aether.core.common.id.Ulid
import com.aether.core.database.dao.AttachmentDao
import com.aether.core.media.transfer.MediaChunking
import java.io.FileNotFoundException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.runBlocking

/** Everything needed to fetch and decrypt a remote encrypted object. [mediaKey] is secret: never log it. */
class EncryptedMediaSpec(val mediaId: String, val mediaKey: ByteArray, val plaintextLength: Long) {
    val chunkCount: Long get() = MediaChunking.chunkCount(plaintextLength)

    override fun toString(): String = "EncryptedMediaSpec(chunks=$chunkCount, length=$plaintextLength)"
}

/**
 * Opaque playback URIs: `aether-media://attachment/<ulid>`. Keys never travel inside URIs (player errors and logs
 * print URIs); the data source resolves them through [EncryptedMediaResolver].
 */
object EncryptedMediaUris {
    const val SCHEME = "aether-media"
    private const val ATTACHMENT = "attachment"

    fun forAttachment(id: Ulid): Uri = Uri.Builder().scheme(SCHEME).authority(ATTACHMENT).appendPath(id.toString()).build()

    fun attachmentId(uri: Uri): Ulid? {
        if (uri.scheme != SCHEME || uri.authority != ATTACHMENT) return null
        return uri.lastPathSegment?.let { runCatching { Ulid.parse(it) }.getOrNull() }
    }
}

/** Resolves a playback URI to its encrypted object. Called on a loader thread (blocking is fine). */
fun interface EncryptedMediaResolver {
    /** @throws FileNotFoundException when the URI does not name a downloadable object. */
    fun resolve(uri: Uri): EncryptedMediaSpec
}

/** Resolves attachment URIs from Room: `remote_id`, `media_key` and plaintext `size_bytes`. */
@Singleton
class RoomEncryptedMediaResolver @Inject constructor(private val dao: AttachmentDao) : EncryptedMediaResolver {
    override fun resolve(uri: Uri): EncryptedMediaSpec {
        val id = EncryptedMediaUris.attachmentId(uri) ?: throw FileNotFoundException("not an attachment uri")
        val row = runBlocking { dao.get(id) } ?: throw FileNotFoundException("unknown attachment")
        val remote = row.remoteId ?: throw FileNotFoundException("attachment not uploaded")
        val key = row.mediaKey?.toByteArray() ?: throw FileNotFoundException("attachment has no key")
        return EncryptedMediaSpec(remote, key, row.sizeBytes)
    }
}
