package com.aether.core.media.playback

import android.net.Uri
import androidx.compose.runtime.Immutable
import com.aether.core.designsystem.audio.PlaybackSpeed
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/**
 * One voice note the player can queue. [key] is the message id the chat list uses to highlight the active bubble;
 * [uri] is either an `aether-media://attachment/<id>` stream or a local file.
 */
@Immutable
data class VoiceTrack(
    val key: String,
    val uri: Uri,
    val durationMs: Long,
    val senderLabel: String,
    val waveform: ImmutableList<Float> = persistentListOf(),
)

/**
 * Consecutive-voice-note auto-play queue. Starting a note queues the voice notes that immediately follow it in the
 * conversation (the caller passes the contiguous run), so a burst of notes plays through like one message.
 */
@Immutable
data class VoicePlaybackQueue(val tracks: ImmutableList<VoiceTrack> = persistentListOf(), val index: Int = -1) {
    val current: VoiceTrack? get() = tracks.getOrNull(index)
    val hasNext: Boolean get() = index in 0 until tracks.lastIndex
    val hasPrevious: Boolean get() = index > 0

    fun advance(): VoicePlaybackQueue = if (hasNext) copy(index = index + 1) else EMPTY

    fun previous(): VoicePlaybackQueue = if (hasPrevious) copy(index = index - 1) else this

    /** Drops tracks whose message was deleted/expired while queued, keeping the current one if it survives. */
    fun retain(keys: Set<String>): VoicePlaybackQueue {
        val currentKey = current?.key
        val kept = tracks.filter { it.key in keys }
        if (kept.isEmpty()) return EMPTY
        val newIndex = kept.indexOfFirst { it.key == currentKey }
        return if (newIndex >= 0) {
            VoicePlaybackQueue(kept.toImmutableList(), newIndex)
        } else {
            val nextAfterRemoved = tracks.drop(index + 1).firstOrNull { it.key in keys }
            nextAfterRemoved?.let { VoicePlaybackQueue(kept.toImmutableList(), kept.indexOf(it)) } ?: EMPTY
        }
    }

    companion object {
        val EMPTY = VoicePlaybackQueue()

        /**
         * Builds the queue starting at [startKey] from a conversation's chronological voice-note run. Only notes at or
         * after the started one are queued; earlier ones were already heard.
         */
        fun startingAt(run: List<VoiceTrack>, startKey: String): VoicePlaybackQueue {
            val start = run.indexOfFirst { it.key == startKey }
            require(start >= 0) { "start track not in run" }
            return VoicePlaybackQueue(run.drop(start).toImmutableList(), 0)
        }
    }
}

/** Global voice playback state: the chat bubbles and the glass mini-player both render from this. */
@Immutable
data class VoicePlaybackState(
    val queue: VoicePlaybackQueue = VoicePlaybackQueue.EMPTY,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: PlaybackSpeed = PlaybackSpeed.Normal,
    val route: AudioRoute = AudioRoute.SPEAKER,
    val error: Boolean = false,
) {
    val current: VoiceTrack? get() = queue.current
    val isActive: Boolean get() = current != null
    val progress: Float get() = if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

    fun isCurrent(key: String): Boolean = current?.key == key

    /** Progress for one bubble: live if it is playing, otherwise 0. */
    fun progressFor(key: String): Float = if (isCurrent(key)) progress else 0f

    /** Position (ms) to seek to for a scrub fraction in the current track. */
    fun seekTarget(fraction: Float): Long = (fraction.coerceIn(0f, 1f) * durationMs).toLong()
}
