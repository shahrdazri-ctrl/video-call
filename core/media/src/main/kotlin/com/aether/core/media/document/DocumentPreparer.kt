package com.aether.core.media.document

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.OpenableColumns
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.media.storage.MediaWorkspace
import com.aether.core.media.transfer.MediaChunking
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A document snapshot ready for the resumable uploader (insert an attachment row pointing at [file]). */
class PreparedDocument(val file: File, val info: DocumentInfo)

class DocumentTooLargeException(size: Long) : IOException("document of $size bytes exceeds the 2 GiB limit")

/**
 * Phase 135 — snapshots a picked file (any type, up to [MediaChunking.MAX_PLAINTEXT_BYTES] ≈ 2 GiB) into app storage
 * so the 64 KB-chunk resumable E2EE upload sees stable bytes even if the original changes, after checking free
 * space. Collects name/MIME/size plus page count (PDF) or duration (audio) for the bubble.
 */
@Singleton
class DocumentPreparer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workspace: MediaWorkspace,
    private val dispatchers: AetherDispatchers,
) {
    /** Free bytes on the volume holding a directory (replaceable in tests; Robolectric reports 0). */
    internal var freeSpace: (File) -> Long = { StatFs(it.path).availableBytes }

    suspend fun prepare(uri: Uri, onProgress: (Float) -> Unit = {}): PreparedDocument = withContext(dispatchers.io) {
        val (name, declaredSize) = queryNameAndSize(uri)
        val mime = context.contentResolver.getType(uri) ?: MIME_OCTET
        if (declaredSize > MediaChunking.MAX_PLAINTEXT_BYTES) throw DocumentTooLargeException(declaredSize)
        val dir = workspace.outgoingDir
        if (declaredSize > 0 && freeSpace(dir) < declaredSize + SPACE_HEADROOM) throw IOException("not enough storage")
        val target = workspace.newOutgoingFile(safeExtension(name))
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("cannot open document")
            input.use { copy(it, target, declaredSize, onProgress) }
        } catch (e: IOException) {
            target.delete()
            throw e
        }
        val kind = DocumentKind.classify(name, mime)
        PreparedDocument(target, DocumentInfo(name, mime, target.length(), kind, pageCount(target, kind), duration(target, kind)))
    }

    /** Reads metadata from an already-local file (e.g. a received document after download). */
    suspend fun inspect(file: File, fileName: String, mimeType: String): DocumentInfo = withContext(dispatchers.io) {
        val kind = DocumentKind.classify(fileName, mimeType)
        DocumentInfo(fileName, mimeType, file.length(), kind, pageCount(file, kind), duration(file, kind))
    }

    private suspend fun copy(input: InputStream, target: File, expected: Long, onProgress: (Float) -> Unit) {
        val buffer = ByteArray(BUFFER)
        var total = 0L
        target.outputStream().use { out ->
            while (true) {
                coroutineContext.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > MediaChunking.MAX_PLAINTEXT_BYTES) throw DocumentTooLargeException(total)
                out.write(buffer, 0, n)
                if (expected > 0) onProgress((total.toFloat() / expected).coerceAtMost(1f))
            }
        }
        onProgress(1f)
    }

    private fun queryNameAndSize(uri: Uri): Pair<String, Long> {
        if (uri.scheme == "file") {
            val f = File(checkNotNull(uri.path))
            return f.name to f.length()
        }
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val name = c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let(c::getString)
                val size = c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let(c::getLong)
                return (name ?: uri.lastPathSegment ?: DEFAULT_NAME) to (size ?: -1L)
            }
        }
        return (uri.lastPathSegment ?: DEFAULT_NAME) to -1L
    }

    private fun pageCount(file: File, kind: DocumentKind): Int? {
        if (kind != DocumentKind.PDF) return null
        return try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { it.pageCount } }
        } catch (e: IOException) {
            SafeLogger.w(TAG, e) { "pdf unreadable" }
            null
        } catch (e: SecurityException) {
            SafeLogger.w(TAG, e) { "pdf is password protected" }
            null
        }
    }

    private fun duration(file: File, kind: DocumentKind): Long? {
        if (kind != DocumentKind.AUDIO) return null
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.absolutePath)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } catch (e: RuntimeException) {
            SafeLogger.w(TAG, e) { "audio unreadable" }
            null
        } finally {
            r.release()
        }
    }

    internal companion object {
        private const val TAG = "DocumentPreparer"
        private const val BUFFER = 256 * 1024
        private const val SPACE_HEADROOM = 64L * 1024 * 1024
        const val MIME_OCTET = "application/octet-stream"
        private const val DEFAULT_NAME = "file"
        private val EXT = Regex("[A-Za-z0-9]{1,10}")

        /** Keeps a short alphanumeric extension from the display name (never path components). */
        fun safeExtension(name: String): String = name.substringAfterLast('.', "").takeIf { EXT.matches(it) }?.lowercase() ?: "bin"
    }
}
