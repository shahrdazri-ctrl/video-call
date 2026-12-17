package com.aether.core.webrtc.audio.spatial

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.aether.core.common.log.SafeLogger
import com.aether.core.webrtc.audio.AudioRoute
import livekit.org.webrtc.AudioTrackSink

/**
 * Plays a [SpatialMixer] through a stereo `VOICE_COMMUNICATION` [AudioTrack] on a dedicated thread (10 ms blocks; the
 * blocking write paces the loop). Only meaningful on headphones: [availableOn] gates the UI toggle.
 */
class SpatialAudioOutput(private val mixer: SpatialMixer) {
    @Volatile
    private var running = false
    private var thread: Thread? = null

    fun sinkFor(id: String): AudioTrackSink = AudioTrackSink { data, bits, rate, channels, frames, _ ->
        mixer.push(id, data, bits, rate, channels, frames)
    }

    fun start() {
        if (running) return
        running = true
        thread = Thread(::loop, "AetherSpatial").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    fun stop() {
        running = false
        thread?.join(JOIN_MS)
        thread = null
    }

    private fun loop() {
        val frames = mixer.sampleRate / BLOCKS_PER_SECOND
        val minBuffer = AudioTrack.getMinBufferSize(mixer.sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(mixer.sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minBuffer, frames * 2 * Float.SIZE_BYTES * 4))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        val block = FloatArray(frames * 2)
        try {
            track.play()
            while (running) {
                mixer.render(block, frames)
                track.write(block, 0, block.size, AudioTrack.WRITE_BLOCKING)
            }
        } catch (e: IllegalStateException) {
            SafeLogger.e(TAG, e) { "spatial output failed" }
        } finally {
            track.stop()
            track.release()
        }
    }

    companion object {
        private const val TAG = "SpatialAudio"
        private const val BLOCKS_PER_SECOND = 100
        private const val JOIN_MS = 500L

        /** Binaural cues only work when each ear gets its own channel. */
        fun availableOn(route: AudioRoute?): Boolean = route == AudioRoute.WIRED_HEADSET || route == AudioRoute.BLUETOOTH
    }
}
