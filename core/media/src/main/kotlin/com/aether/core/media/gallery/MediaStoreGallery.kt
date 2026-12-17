package com.aether.core.media.gallery

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import com.aether.core.common.dispatchers.AetherDispatchers
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

@Immutable
data class GalleryItem(
    val uri: Uri,
    val isVideo: Boolean,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val durationMs: Long,
    val dateAddedSec: Long,
    val mimeType: String,
)

/** What the custom sheet may show. Android 14 "Selected photos" access is PARTIAL. */
enum class GalleryAccess { FULL, PARTIAL, NONE }

/** Runtime permissions for the custom MediaStore sheet (the system Photo Picker needs none). */
object GalleryPermissions {
    fun required(sdk: Int = Build.VERSION.SDK_INT): Array<String> = when {
        sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        sdk >= Build.VERSION_CODES.TIRAMISU -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun access(context: Context): GalleryAccess {
        fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
        val sdk = Build.VERSION.SDK_INT
        return when {
            sdk >= Build.VERSION_CODES.TIRAMISU &&
                granted(Manifest.permission.READ_MEDIA_IMAGES) && granted(Manifest.permission.READ_MEDIA_VIDEO) -> GalleryAccess.FULL
            sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ->
                GalleryAccess.PARTIAL
            sdk < Build.VERSION_CODES.TIRAMISU && granted(Manifest.permission.READ_EXTERNAL_STORAGE) -> GalleryAccess.FULL
            else -> GalleryAccess.NONE
        }
    }
}

/**
 * Fast MediaStore source for the custom gallery sheet: newest-first images and videos with the size/dimension/duration
 * columns the cost estimator needs, paged with `QUERY_ARG_LIMIT/OFFSET`, plus a change signal for live refresh.
 */
@Singleton
class MediaStoreGallery @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: AetherDispatchers,
) {
    private val collection: Uri = MediaStore.Files.getContentUri(VOLUME)

    suspend fun page(offset: Int, limit: Int = PAGE_SIZE): List<GalleryItem> = withContext(dispatchers.io) {
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, SELECTION)
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, SELECTION_ARGS)
            putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.MediaColumns.DATE_ADDED))
            putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
            putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
            putInt(ContentResolver.QUERY_ARG_OFFSET, offset)
        }
        context.contentResolver.query(collection, PROJECTION, args, null)?.use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val type = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val w = c.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
            val h = c.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
            val size = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val duration = c.getColumnIndexOrThrow(MediaStore.Video.VideoColumns.DURATION)
            val date = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val mime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val out = ArrayList<GalleryItem>(c.count)
            while (c.moveToNext()) {
                val isVideo = c.getInt(type) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val base = if (isVideo) MediaStore.Video.Media.getContentUri(VOLUME) else MediaStore.Images.Media.getContentUri(VOLUME)
                out += GalleryItem(
                    uri = ContentUris.withAppendedId(base, c.getLong(id)),
                    isVideo = isVideo,
                    width = c.getInt(w),
                    height = c.getInt(h),
                    sizeBytes = c.getLong(size),
                    durationMs = if (isVideo) c.getLong(duration) else 0,
                    dateAddedSec = c.getLong(date),
                    mimeType = c.getString(mime).orEmpty(),
                )
            }
            out
        }.orEmpty()
    }

    /** Emits Unit whenever the media library changes (new photo taken, deletion, partial-access grant). */
    fun changes(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        context.contentResolver.registerContentObserver(collection, true, observer)
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }

    internal companion object {
        const val PAGE_SIZE = 120
        private val VOLUME = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.VOLUME_EXTERNAL else "external"
        private const val SELECTION = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        private val SELECTION_ARGS = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
        )
        private val PROJECTION = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.SIZE,
            MediaStore.Video.VideoColumns.DURATION,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.MIME_TYPE,
        )
    }
}
