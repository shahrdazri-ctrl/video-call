package com.aether.core.media.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import com.aether.core.media.transfer.download.EncryptedChunkDataSource
import com.aether.core.media.transfer.download.EncryptedMediaUris
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/**
 * Routes `aether-media://` URIs to [EncryptedChunkDataSource] (stream-while-downloading) and everything else
 * (`file://`, `content://`, `asset://`) to Media3's [DefaultDataSource]. Every player in the app uses this, so a
 * bubble can switch from streaming to its downloaded file without changing players.
 */
@OptIn(UnstableApi::class)
class AetherMediaDataSource(private val encrypted: DataSource, private val local: DataSource) : DataSource {
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        encrypted.addTransferListener(transferListener)
        local.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        check(active == null) { "already open" }
        val target = if (dataSpec.uri.scheme == EncryptedMediaUris.SCHEME) encrypted else local
        active = target
        return target.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = checkNotNull(active) { "not open" }.read(buffer, offset, length)

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

    override fun close() {
        try {
            active?.close()
        } finally {
            active = null
        }
    }

    class Factory @Inject constructor(
        @ApplicationContext private val context: Context,
        private val encrypted: EncryptedChunkDataSource.Factory,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            AetherMediaDataSource(encrypted.createDataSource(), DefaultDataSource.Factory(context).createDataSource())
    }
}
