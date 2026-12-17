package com.aether.core.webrtc.watch

import com.aether.core.common.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The local media player as Watch-Together sees it (implemented over Media3 in `:feature:calls`). */
interface WatchPlayer {
    val positionMs: Long
    val isPlaying: Boolean
    fun seekTo(positionMs: Long)
    fun setPlaying(playing: Boolean)
    fun setRate(rate: Float)
}

/** One inbound message with the sender's id (participant id; the 1:1 peer for P2P calls). */
class WatchEnvelope(val from: String, val bytes: ByteArray)

/**
 * Synchronised playback during a call (Phase 159). Local user actions ([play], [pause], [seek]) publish a new
 * [WatchMessage.State] (seq + 1); remote states are adopted last-writer-wins and followed with [WatchSyncPolicy]
 * every [syncIntervalMs]. Clock offsets come from periodic ping/pong. Both members must have the same media
 * ([mediaId] is a hash of the shared file's content).
 */
class WatchTogetherSession(
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val localId: String,
    val mediaId: Long,
    private val player: WatchPlayer,
    incoming: Flow<WatchEnvelope>,
    private val send: (ByteArray) -> Unit,
    private val syncIntervalMs: Long = SYNC_INTERVAL_MS,
) {
    private val offsets = HashMap<String, ClockOffsetEstimator>()
    private var authority: Pair<WatchMessage.State, String>? = null
    private val _shared = MutableStateFlow<WatchMessage.State?>(null)
    val shared: StateFlow<WatchMessage.State?> = _shared.asStateFlow()

    private val jobs: List<Job> = listOf(
        scope.launch { incoming.collect(::onEnvelope) },
        scope.launch {
            while (true) {
                send(WatchMessage.encode(WatchMessage.Ping(clock.nowMillis())))
                delay(syncIntervalMs)
                follow()
            }
        },
    )

    fun play() = publish(playing = true, positionMs = player.positionMs)
    fun pause() = publish(playing = false, positionMs = player.positionMs)
    fun seek(positionMs: Long) = publish(playing = player.isPlaying, positionMs = positionMs)

    fun close() = jobs.forEach(Job::cancel)

    private fun publish(playing: Boolean, positionMs: Long) {
        val seq = (authority?.first?.seq ?: 0) + 1
        val state = WatchMessage.State(mediaId, playing, positionMs, clock.nowMillis(), 1f, seq)
        adopt(state, localId)
        player.seekTo(positionMs)
        player.setPlaying(playing)
        player.setRate(1f)
        send(WatchMessage.encode(state))
    }

    private fun onEnvelope(envelope: WatchEnvelope) {
        when (val m = WatchMessage.decode(envelope.bytes)) {
            is WatchMessage.Ping -> {
                val now = clock.nowMillis()
                send(WatchMessage.encode(WatchMessage.Pong(m.t0, now, clock.nowMillis())))
            }
            is WatchMessage.Pong -> offsets.getOrPut(envelope.from) { ClockOffsetEstimator() }.add(m, clock.nowMillis())
            is WatchMessage.State -> {
                if (m.mediaId != mediaId) return
                val current = authority
                val newer = current == null || m.seq > current.first.seq ||
                    (m.seq == current.first.seq && envelope.from < current.second)
                if (newer) {
                    adopt(m, envelope.from)
                    follow()
                }
            }
            null -> Unit
        }
    }

    private fun adopt(state: WatchMessage.State, from: String) {
        authority = state to from
        _shared.value = state
    }

    /** Applies the drift policy against the current authority (no-op when we are the authority). */
    private fun follow() {
        val (state, from) = authority ?: return
        if (from == localId) return
        val offset = offsets[from]?.offsetMs ?: 0L
        when (val action = WatchSyncPolicy.decide(state, player.positionMs, player.isPlaying, clock.nowMillis(), offset)) {
            SyncAction.None -> Unit
            is SyncAction.Seek -> {
                player.seekTo(action.positionMs)
                player.setPlaying(action.playing)
                player.setRate(state.rate)
            }
            is SyncAction.SetPlaying -> {
                player.seekTo(action.positionMs)
                player.setPlaying(action.playing)
            }
            is SyncAction.Nudge -> player.setRate(action.rate)
        }
    }

    private companion object {
        const val SYNC_INTERVAL_MS = 2_000L
    }
}
