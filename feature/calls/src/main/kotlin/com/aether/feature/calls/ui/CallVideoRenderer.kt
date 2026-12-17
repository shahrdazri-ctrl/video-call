package com.aether.feature.calls.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.aether.core.webrtc.engine.PeerConnectionFactoryProvider
import io.livekit.android.renderer.TextureViewRenderer
import javax.inject.Inject
import livekit.org.webrtc.EglBase
import livekit.org.webrtc.RendererCommon
import livekit.org.webrtc.VideoSink

/** Shared EGL context of the WebRTC engine, needed by every video renderer. */
fun interface CallVideoRenderContext {
    fun eglContext(): EglBase.Context
}

class WebRtcVideoRenderContext @Inject constructor(private val factory: PeerConnectionFactoryProvider) : CallVideoRenderContext {
    override fun eglContext(): EglBase.Context = factory.eglBase.eglBaseContext
}

/** A frame source a renderer can subscribe to: the 1:1 `livekit.org.webrtc.VideoTrack` or a LiveKit room track. */
interface VideoSource {
    fun attach(sink: VideoSink)
    fun detach(sink: VideoSink)
}

class WebRtcTrackSource(private val track: livekit.org.webrtc.VideoTrack) : VideoSource {
    override fun attach(sink: VideoSink) = track.addSink(sink)
    override fun detach(sink: VideoSink) = track.removeSink(sink)

    override fun equals(other: Any?): Boolean = other is WebRtcTrackSource && other.track === track
    override fun hashCode(): Int = System.identityHashCode(track)
}

class LiveKitTrackSource(private val track: io.livekit.android.room.track.VideoTrack) : VideoSource {
    override fun attach(sink: VideoSink) = track.addRenderer(sink)
    override fun detach(sink: VideoSink) = track.removeRenderer(sink)

    override fun equals(other: Any?): Boolean = other is LiveKitTrackSource && other.track === track
    override fun hashCode(): Int = System.identityHashCode(track)
}

/**
 * Hardware-accelerated video tile. Uses a [TextureViewRenderer] (not a SurfaceView) so Compose clipping, rounded
 * corners, alpha and the draggable self-view all compose correctly; the renderer is released with the composable.
 */
@Composable
fun CallVideo(
    source: VideoSource,
    context: CallVideoRenderContext,
    modifier: Modifier = Modifier,
    mirror: Boolean = false,
    fill: Boolean = true,
    onFirstFrame: () -> Unit = {},
    onResolution: (width: Int, height: Int) -> Unit = { _, _ -> },
) {
    var renderer by remember { mutableStateOf<TextureViewRenderer?>(null) }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureViewRenderer(ctx).apply {
                init(
                    context.eglContext(),
                    object : RendererCommon.RendererEvents {
                        override fun onFirstFrameRendered() {
                            post { onFirstFrame() }
                        }

                        override fun onFrameResolutionChanged(width: Int, height: Int, rotation: Int) {
                            val quarter = rotation % HALF_TURN != 0
                            post { if (quarter) onResolution(height, width) else onResolution(width, height) }
                        }
                    },
                )
                setEnableHardwareScaler(true)
                renderer = this
            }
        },
        update = { view ->
            view.setMirror(mirror)
            view.setScalingType(if (fill) RendererCommon.ScalingType.SCALE_ASPECT_FILL else RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        },
        onRelease = { view ->
            view.release()
            renderer = null
        },
    )
    val sink = renderer
    if (sink != null) {
        DisposableEffect(source, sink) {
            source.attach(sink)
            onDispose { source.detach(sink) }
        }
    }
}

private const val HALF_TURN = 180
