package com.aether.core.webrtc.engine

import java.util.concurrent.CopyOnWriteArraySet
import javax.inject.Inject
import javax.inject.Singleton

/** Receives decoded far-end PCM (16-bit little-endian interleaved) as it is played out. */
fun interface PlaybackPcmListener {
    fun onPcm(sampleRate: Int, channels: Int, pcm16le: ByteArray)
}

/**
 * Fan-out point for decoded call audio. The audio device module calls [onPlayback] on its playout thread; consumers
 * (live captions, Phase 157) register listeners. Listeners must be fast and copy what they keep.
 */
@Singleton
class CallAudioTaps @Inject constructor() {
    private val listeners = CopyOnWriteArraySet<PlaybackPcmListener>()

    fun addPlaybackListener(listener: PlaybackPcmListener) {
        listeners.add(listener)
    }

    fun removePlaybackListener(listener: PlaybackPcmListener) {
        listeners.remove(listener)
    }

    val hasListeners: Boolean get() = listeners.isNotEmpty()

    fun onPlayback(sampleRate: Int, channels: Int, pcm16le: ByteArray) {
        if (listeners.isEmpty()) return
        listeners.forEach { it.onPcm(sampleRate, channels, pcm16le) }
    }
}
