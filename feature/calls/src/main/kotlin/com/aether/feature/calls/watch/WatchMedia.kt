package com.aether.feature.calls.watch

import android.content.Context
import android.net.Uri
import androidx.media3.common.Player
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.webrtc.watch.WatchPlayer
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/**
 * Identifies the video both members of a Watch-Together session play (Phase 159): the id is derived from the file's
 * bytes, so two copies of the same file match whatever their names or paths.
 */
fun interface WatchMediaIds {
    /** `null` when the file cannot be read. */
    suspend fun mediaId(uri: Uri): Long?

    companion object {
        private const val BUFFER = 64 * 1024

        /** First 8 bytes (big-endian) of the SHA-256 of the whole stream. Blocking; call off the main thread. */
        fun of(stream: InputStream): Long {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
            return ByteBuffer.wrap(digest.digest()).long
        }
    }
}

class ContentWatchMediaIds @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: AetherDispatchers,
) : WatchMediaIds {
    override suspend fun mediaId(uri: Uri): Long? = withContext(dispatchers.io) {
        try {
            context.contentResolver.openInputStream(uri)?.use(WatchMediaIds::of)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            SafeLogger.w(TAG, e) { "watch-together media unreadable" }
            null
        } catch (e: SecurityException) {
            SafeLogger.w(TAG, e) { "watch-together media permission revoked" }
            null
        }
    }

    private companion object {
        const val TAG = "WatchMedia"
    }
}

/** [WatchPlayer] over a Media3 [Player]; the session drives it from the main thread, as Media3 requires. */
class Media3WatchPlayer(private val player: Player) : WatchPlayer {
    override val positionMs: Long get() = player.currentPosition
    override val isPlaying: Boolean get() = player.playWhenReady

    override fun seekTo(positionMs: Long) = player.seekTo(positionMs)

    override fun setPlaying(playing: Boolean) {
        player.playWhenReady = playing
    }

    override fun setRate(rate: Float) = player.setPlaybackSpeed(rate)
}
