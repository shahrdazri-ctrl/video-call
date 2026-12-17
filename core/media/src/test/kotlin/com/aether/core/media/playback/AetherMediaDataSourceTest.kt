package com.aether.core.media.playback

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import com.aether.core.common.id.Ulid
import com.aether.core.media.transfer.download.EncryptedMediaUris
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AetherMediaDataSourceTest {
    private val streamed = byteArrayOf(9, 8, 7, 6)

    private fun readAll(source: AetherMediaDataSource, uri: Uri): ByteArray {
        val length = source.open(DataSpec(uri)).toInt()
        val out = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = source.read(out, read, length - read)
            if (n < 0) break
            read += n
        }
        source.close()
        return out
    }

    @Test
    fun routesBySchemeAndCanReopen() {
        val source = AetherMediaDataSource(ByteArrayDataSource(streamed), FileDataSource())
        val file = File.createTempFile("voice", ".ogg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val encrypted = EncryptedMediaUris.forAttachment(Ulid.parse("01HZY3V6Q4N8W9X2K5M7P0R1ST"))
        assertArrayEquals(streamed, readAll(source, encrypted))
        assertArrayEquals(byteArrayOf(1, 2, 3), readAll(source, Uri.fromFile(file)))
        assertEquals(null, source.uri)
        file.delete()
    }
}
