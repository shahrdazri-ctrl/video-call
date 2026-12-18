package com.aether.core.media.gallery

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.aether.core.media.testing.TestDispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaStoreGalleryTest {

    /** Minimal MediaStore stand-in that records the paging arguments it was queried with. */
    class FakeMediaProvider : ContentProvider() {
        var lastArgs: Bundle? = null

        override fun onCreate(): Boolean = true

        override fun query(uri: Uri, projection: Array<out String>?, queryArgs: Bundle?, cancellationSignal: CancellationSignal?): Cursor {
            lastArgs = queryArgs
            return MatrixCursor(projection).apply {
                addRow(arrayOf<Any?>(7L, MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE, 640, 480, 1234L, null, 100L, "image/jpeg"))
                addRow(arrayOf<Any?>(8L, MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO, 1920, 1080, 99_000L, 4_500L, 90L, null))
            }
        }

        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    @Test
    fun pageMapsCursorRowsToGalleryItems() = runTest {
        val provider = Robolectric.setupContentProvider(FakeMediaProvider::class.java, MediaStore.AUTHORITY)
        val gallery = MediaStoreGallery(ApplicationProvider.getApplicationContext(), TestDispatchers())

        val page = gallery.page(offset = 240, limit = 2)

        assertEquals(2, page.size)
        val image = page[0]
        assertFalse(image.isVideo)
        assertEquals(0L, image.durationMs)
        assertEquals("image/jpeg", image.mimeType)
        assertTrue(image.uri.toString().contains("images"))
        val video = page[1]
        assertTrue(video.isVideo)
        assertEquals(4_500L, video.durationMs)
        assertEquals("", video.mimeType)
        assertTrue(video.uri.toString().endsWith("/8"))
        assertEquals(240, provider.lastArgs?.getInt(android.content.ContentResolver.QUERY_ARG_OFFSET))
        assertEquals(2, provider.lastArgs?.getInt(android.content.ContentResolver.QUERY_ARG_LIMIT))
    }

    @Test
    fun changesEmitWhenTheLibraryIsNotified() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val gallery = MediaStoreGallery(context, TestDispatchers())
        gallery.changes().test {
            context.contentResolver.notifyChange(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), null)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            assertEquals(Unit, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }
}
