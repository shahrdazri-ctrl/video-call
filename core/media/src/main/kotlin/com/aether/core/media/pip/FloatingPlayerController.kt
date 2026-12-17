package com.aether.core.media.pip

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.annotation.MainThread
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.aether.core.media.playback.AetherMediaDataSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@Immutable
data class FloatingPlayerState(
    val uri: Uri? = null,
    val sourceKey: String? = null,
    val aspect: Float = 16f / 9f,
    val isPlaying: Boolean = false,
    val corner: FloatingCorner = FloatingCorner.BOTTOM_END,
    val inSystemPip: Boolean = false,
) {
    val isVisible: Boolean get() = uri != null
}

/**
 * App-wide "pop out" video player (Phase 137): any chat video or media stream can continue in a floating,
 * draggable mini window while the user keeps chatting, or in OS Picture-in-Picture when the app is backgrounded.
 * One player instance survives navigation; it streams encrypted media through [AetherMediaDataSource].
 */
@OptIn(UnstableApi::class)
@Singleton
class FloatingPlayerController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dataSourceFactory: AetherMediaDataSource.Factory,
) {
    private val _state = MutableStateFlow(FloatingPlayerState())
    val state: StateFlow<FloatingPlayerState> = _state.asStateFlow()

    var player: ExoPlayer? = null
        private set

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = _state.update { it.copy(isPlaying = isPlaying) }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                val aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                _state.update { it.copy(aspect = aspect) }
            }
        }
    }

    /** Pops [uri] out into the floating window, resuming at [positionMs]. [sourceKey] identifies the message. */
    @MainThread
    fun popOut(uri: Uri, sourceKey: String, positionMs: Long = 0, aspect: Float = 16f / 9f) {
        val p = player ?: ExoPlayer.Builder(context).setLooper(Looper.getMainLooper()).build().also {
            it.addListener(listener)
            player = it
        }
        p.setMediaSource(ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(MediaItem.fromUri(uri)), positionMs)
        p.prepare()
        p.play()
        _state.update { it.copy(uri = uri, sourceKey = sourceKey, aspect = aspect) }
    }

    @MainThread
    fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.play()
    }

    @MainThread
    fun moveTo(corner: FloatingCorner) = _state.update { it.copy(corner = corner) }

    /** The host activity reports OS PiP transitions so the overlay hides its chrome. */
    @MainThread
    fun onSystemPipChanged(inPip: Boolean) = _state.update { it.copy(inSystemPip = inPip) }

    /** Current position, for handing playback back to the full-screen viewer. */
    fun positionMs(): Long = player?.currentPosition ?: 0

    @MainThread
    fun close() {
        player?.run {
            removeListener(listener)
            release()
        }
        player = null
        _state.update { FloatingPlayerState(corner = it.corner) }
    }
}
