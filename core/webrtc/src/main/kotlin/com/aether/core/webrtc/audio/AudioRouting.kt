package com.aether.core.webrtc.audio

import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.StateFlow

enum class AudioRoute { EARPIECE, SPEAKER, WIRED_HEADSET, BLUETOOTH }

data class AudioRouteState(
    val selected: AudioRoute?,
    val available: ImmutableList<AudioRoute>,
    /** Human readable device name for the selected route (e.g. the Bluetooth headset's name). */
    val selectedName: String? = null,
) {
    companion object {
        val EMPTY = AudioRouteState(null, persistentListOf())
    }
}

/** Call audio routing (earpiece / speaker / wired / Bluetooth), Phase 149. */
interface AudioRouting {
    val state: StateFlow<AudioRouteState>

    /** Starts device discovery (Bluetooth/wired listeners). */
    fun start()

    /** Takes audio focus and applies `MODE_IN_COMMUNICATION` with the selected device. */
    fun activate()

    fun select(route: AudioRoute)

    fun stop()

    /** Default route policy: video calls start on the speaker unless a headset is connected. */
    fun preferredRoute(video: Boolean, available: List<AudioRoute>): AudioRoute? = when {
        AudioRoute.BLUETOOTH in available -> AudioRoute.BLUETOOTH
        AudioRoute.WIRED_HEADSET in available -> AudioRoute.WIRED_HEADSET
        video && AudioRoute.SPEAKER in available -> AudioRoute.SPEAKER
        AudioRoute.EARPIECE in available -> AudioRoute.EARPIECE
        else -> available.firstOrNull()
    }
}
