package com.aether.core.media.voice

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.media.network.MediaNetworkProfileSource
import com.aether.core.media.storage.MediaWorkspace
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** A finished recording, ready for review or upload. */
class RecordedVoiceNote(
    val file: File,
    val mimeType: String,
    val durationMs: Long,
    /** 64 bytes, one per bucket (0..255) — `MediaAttachment.waveform`. */
    val waveform: ByteArray,
    val config: VoiceEncoderConfig,
)

/**
 * Phase 127 — MediaRecorder-backed voice-note engine: Opus/Ogg (API 29+) or HE-AAC/MP4 (API 26–28) at the bitrate
 * [VoiceBitratePolicy] picks for the live network profile, live amplitude sampling every 50 ms, pause/resume
 * (`MediaRecorder.pause`, API 24+) with pause-aware duration, and a 64-bucket waveform on stop.
 * Not thread-safe: drive it from one coroutine context (the controller uses the main dispatcher; MediaRecorder
 * calls are cheap control calls, encoding happens on the platform's own threads).
 */
class VoiceNoteRecorder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workspace: MediaWorkspace,
    private val network: MediaNetworkProfileSource,
    private val clock: Clock,
    private val dispatchers: AetherDispatchers,
) {
    @Volatile private var recorder: MediaRecorder? = null
    private var output: File? = null
    private var config: VoiceEncoderConfig? = null
    private var sampler: Job? = null
    private val samples = ArrayList<Float>()
    private var startedNanos = 0L
    private var pausedAccumNanos = 0L
    private var pausedAtNanos = 0L
    @Volatile private var paused = false

    private val _amplitudes = MutableStateFlow<ImmutableList<Float>>(persistentListOf())
    val amplitudes: StateFlow<ImmutableList<Float>> = _amplitudes.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    val isRecording: Boolean get() = recorder != null

    /** Starts recording into a new outgoing file; requires `RECORD_AUDIO`. */
    fun start(scope: CoroutineScope) {
        check(recorder == null) { "already recording" }
        val cfg = VoiceBitratePolicy.config(network.state.value.profile)
        val file = workspace.newOutgoingFile(cfg.codec.extension)
        val r = newRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(cfg.outputFormat)
            r.setAudioEncoder(cfg.audioEncoder)
            r.setAudioEncodingBitRate(cfg.bitrate)
            r.setAudioSamplingRate(cfg.sampleRate)
            r.setAudioChannels(cfg.channels)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
        } catch (e: IOException) {
            r.release()
            file.delete()
            throw e
        } catch (e: RuntimeException) {
            r.release()
            file.delete()
            throw IOException("microphone unavailable", e)
        }
        recorder = r
        output = file
        config = cfg
        samples.clear()
        _amplitudes.value = persistentListOf()
        startedNanos = clock.monotonicNanos()
        pausedAccumNanos = 0
        paused = false
        sampler = scope.launch(dispatchers.default) { sample() }
    }

    fun pause() {
        val r = recorder ?: return
        if (paused) return
        r.pause()
        paused = true
        pausedAtNanos = clock.monotonicNanos()
    }

    fun resume() {
        val r = recorder ?: return
        if (!paused) return
        r.resume()
        pausedAccumNanos += clock.monotonicNanos() - pausedAtNanos
        paused = false
    }

    /** Stops and finalizes the file; returns null if the recorder produced nothing usable (e.g. stopped instantly). */
    fun stop(): RecordedVoiceNote? {
        val r = recorder ?: return null
        val file = checkNotNull(output)
        val cfg = checkNotNull(config)
        val duration = currentElapsedMs()
        sampler?.cancel()
        recorder = null
        val ok = try {
            r.stop()
            true
        } catch (e: RuntimeException) {
            // MediaRecorder throws when stopped before any data was written.
            SafeLogger.w(TAG, e) { "recording too short to finalize" }
            false
        } finally {
            r.release()
        }
        if (!ok) {
            file.delete()
            return null
        }
        _elapsedMs.value = duration
        return RecordedVoiceNote(file, cfg.codec.mimeType, duration, WaveformBuilder.buckets(samples), cfg)
    }

    fun cancel() {
        stop()?.file?.delete()
        output?.delete()
        output = null
        _elapsedMs.value = 0
        _amplitudes.value = persistentListOf()
    }

    private suspend fun sample() {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            val r = recorder ?: break
            if (!paused) {
                val level = WaveformBuilder.normalize(runCatching { r.maxAmplitude }.getOrDefault(0))
                samples += level
                _amplitudes.value = samples.takeLast(LIVE_WINDOW).toImmutableList()
            }
            _elapsedMs.value = currentElapsedMs()
            delay(SAMPLE_INTERVAL_MS)
        }
    }

    private fun currentElapsedMs(): Long {
        val now = clock.monotonicNanos()
        val pausedNow = if (paused) now - pausedAtNanos else 0
        return (now - startedNanos - pausedAccumNanos - pausedNow) / 1_000_000
    }

    @Suppress("DEPRECATION")
    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()

    private companion object {
        const val TAG = "VoiceRecorder"
        const val SAMPLE_INTERVAL_MS = 50L
        const val LIVE_WINDOW = 120
    }
}
