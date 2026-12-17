package com.aether.core.webrtc.watch

import java.nio.ByteBuffer

/**
 * Watch-Together wire messages (Phase 159), exchanged over the call's E2EE data path (1:1 data channel or group data
 * topic [TOPIC]). All carry the magic byte `'W'` so they never collide with 2-byte call control messages.
 */
sealed interface WatchMessage {
    /** Authoritative playback state, last-writer-wins by ([seq], sender id). */
    data class State(
        val mediaId: Long,
        val playing: Boolean,
        val positionMs: Long,
        /** Sender's clock when [positionMs] was sampled. */
        val stampMs: Long,
        val rate: Float,
        val seq: Long,
    ) : WatchMessage

    data class Ping(val t0: Long) : WatchMessage

    /** Reply to [Ping]: echo [t0], receive time [t1], send time [t2] (receiver's clock). */
    data class Pong(val t0: Long, val t1: Long, val t2: Long) : WatchMessage

    companion object {
        const val TOPIC = "aether.watch"
        private const val MAGIC: Byte = 0x57
        private const val STATE: Byte = 1
        private const val PING: Byte = 2
        private const val PONG: Byte = 3
        private const val STATE_SIZE = 2 + 8 + 1 + 8 + 8 + 4 + 8
        private const val PING_SIZE = 2 + 8
        private const val PONG_SIZE = 2 + 8 * 3

        fun encode(m: WatchMessage): ByteArray = when (m) {
            is State -> ByteBuffer.allocate(STATE_SIZE).put(MAGIC).put(STATE).putLong(m.mediaId)
                .put(if (m.playing) 1 else 0).putLong(m.positionMs).putLong(m.stampMs).putFloat(m.rate).putLong(m.seq).array()
            is Ping -> ByteBuffer.allocate(PING_SIZE).put(MAGIC).put(PING).putLong(m.t0).array()
            is Pong -> ByteBuffer.allocate(PONG_SIZE).put(MAGIC).put(PONG).putLong(m.t0).putLong(m.t1).putLong(m.t2).array()
        }

        fun decode(bytes: ByteArray): WatchMessage? {
            if (bytes.size < 2 || bytes[0] != MAGIC) return null
            val b = ByteBuffer.wrap(bytes, 2, bytes.size - 2)
            return when {
                bytes[1] == STATE && bytes.size == STATE_SIZE -> {
                    val media = b.long
                    val playing = b.get().toInt() != 0
                    val state = State(media, playing, b.long, b.long, b.float, b.long)
                    state.takeIf { it.rate in MIN_RATE..MAX_RATE && it.positionMs >= 0 }
                }
                bytes[1] == PING && bytes.size == PING_SIZE -> Ping(b.long)
                bytes[1] == PONG && bytes.size == PONG_SIZE -> Pong(b.long, b.long, b.long)
                else -> null
            }
        }

        private const val MIN_RATE = 0.25f
        private const val MAX_RATE = 4f
    }
}

/**
 * NTP-style offset of a peer's clock (`peer = local + offset`): of the last [window] round trips, the one with the
 * smallest RTT is trusted (queueing delay only ever adds error).
 */
class ClockOffsetEstimator(private val window: Int = WINDOW) {
    private data class Sample(val offset: Long, val rtt: Long)

    private val samples = ArrayDeque<Sample>()

    fun add(pong: WatchMessage.Pong, t3: Long) {
        val rtt = (t3 - pong.t0) - (pong.t2 - pong.t1)
        if (rtt < 0) return
        val offset = ((pong.t1 - pong.t0) + (pong.t2 - t3)) / 2
        samples.addLast(Sample(offset, rtt))
        while (samples.size > window) samples.removeFirst()
    }

    val offsetMs: Long? get() = samples.minByOrNull { it.rtt }?.offset
    val rttMs: Long? get() = samples.minByOrNull { it.rtt }?.rtt

    private companion object {
        const val WINDOW = 8
    }
}

/** What the local player should do to follow the shared state. */
sealed interface SyncAction {
    data object None : SyncAction
    data class Seek(val positionMs: Long, val playing: Boolean) : SyncAction

    /** Small drift: nudge the playback rate instead of a visible jump. */
    data class Nudge(val rate: Float) : SyncAction
    data class SetPlaying(val playing: Boolean, val positionMs: Long) : SyncAction
}

/** Pure drift policy for Watch-Together. */
object WatchSyncPolicy {
    const val SEEK_THRESHOLD_MS = 1_000L
    const val NUDGE_THRESHOLD_MS = 80L
    const val NUDGE = 0.05f

    /** Where the shared playhead is at local time [localNowMs], given the sender's clock offset. */
    fun expectedPosition(state: WatchMessage.State, localNowMs: Long, offsetMs: Long): Long {
        if (!state.playing) return state.positionMs
        val elapsed = (localNowMs + offsetMs - state.stampMs).coerceAtLeast(0)
        return state.positionMs + (elapsed * state.rate).toLong()
    }

    fun decide(
        state: WatchMessage.State,
        localPositionMs: Long,
        localPlaying: Boolean,
        localNowMs: Long,
        offsetMs: Long,
    ): SyncAction {
        val target = expectedPosition(state, localNowMs, offsetMs)
        val drift = localPositionMs - target
        return when {
            localPlaying != state.playing && kotlin.math.abs(drift) < SEEK_THRESHOLD_MS -> SyncAction.SetPlaying(state.playing, target)
            kotlin.math.abs(drift) >= SEEK_THRESHOLD_MS || localPlaying != state.playing -> SyncAction.Seek(target, state.playing)
            !state.playing -> SyncAction.None
            drift > NUDGE_THRESHOLD_MS -> SyncAction.Nudge(state.rate * (1 - NUDGE))
            drift < -NUDGE_THRESHOLD_MS -> SyncAction.Nudge(state.rate * (1 + NUDGE))
            else -> SyncAction.Nudge(state.rate)
        }
    }
}
