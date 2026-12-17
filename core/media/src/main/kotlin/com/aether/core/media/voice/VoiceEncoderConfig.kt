package com.aether.core.media.voice

import android.media.MediaRecorder
import android.os.Build
import com.aether.core.media.network.MediaNetworkProfile

/** Container/codec pair for a voice note. */
enum class VoiceCodec(val mimeType: String, val extension: String) {
    /** API 29+: Opus in Ogg (`MediaRecorder.OutputFormat.OGG` + `AudioEncoder.OPUS`). */
    OPUS_OGG("audio/ogg", "ogg"),

    /** API 26–28 fallback: HE-AAC v1 in MP4. */
    HE_AAC_MP4("audio/mp4", "m4a"),
}

data class VoiceEncoderConfig(val codec: VoiceCodec, val bitrate: Int, val sampleRate: Int, val channels: Int = 1) {
    val outputFormat: Int
        get() = when (codec) {
            VoiceCodec.OPUS_OGG -> OUTPUT_FORMAT_OGG
            VoiceCodec.HE_AAC_MP4 -> MediaRecorder.OutputFormat.MPEG_4
        }

    val audioEncoder: Int
        get() = when (codec) {
            VoiceCodec.OPUS_OGG -> AUDIO_ENCODER_OPUS
            VoiceCodec.HE_AAC_MP4 -> MediaRecorder.AudioEncoder.HE_AAC
        }

    /** Payload bytes per second of audio (container overhead excluded). */
    val bytesPerSecond: Int get() = bitrate / 8

    private companion object {
        // MediaRecorder.OutputFormat.OGG / AudioEncoder.OPUS (API 29); literal values keep the class loadable on 26–28.
        const val OUTPUT_FORMAT_OGG = 11
        const val AUDIO_ENCODER_OPUS = 7
    }
}

/**
 * Phase 127 — bitrate selection for voice notes: **8 kbps on `SURVIVAL_2G`** (≈ 1 KB/s, a 1-minute note ≈ 60 KB)
 * up to **24 kbps on Wi-Fi**, always clamped to Opus' speech-useful range. HE-AAC (pre-Q fallback) cannot go that
 * low reliably, so its floor is 16 kbps.
 */
object VoiceBitratePolicy {
    const val OPUS_MIN_BPS = 6_000
    const val OPUS_MAX_BPS = 24_000
    const val AAC_MIN_BPS = 16_000
    const val AAC_MAX_BPS = 32_000

    fun opusBitrate(profile: MediaNetworkProfile): Int = when (profile) {
        MediaNetworkProfile.OFFLINE, MediaNetworkProfile.SURVIVAL_2G -> 8_000
        MediaNetworkProfile.CONSTRAINED_3G -> 12_000
        MediaNetworkProfile.STANDARD_4G -> 16_000
        MediaNetworkProfile.UNLIMITED_WIFI -> 24_000
    }.coerceIn(OPUS_MIN_BPS, OPUS_MAX_BPS)

    /** Narrow/wideband at low rates (SILK territory), fullband only when there are bits to spend. */
    fun opusSampleRate(bitrate: Int): Int = when {
        bitrate <= 8_000 -> 16_000
        bitrate <= 16_000 -> 24_000
        else -> 48_000
    }

    fun config(profile: MediaNetworkProfile, sdkInt: Int = Build.VERSION.SDK_INT): VoiceEncoderConfig =
        if (sdkInt >= Build.VERSION_CODES.Q) {
            val bitrate = opusBitrate(profile)
            VoiceEncoderConfig(VoiceCodec.OPUS_OGG, bitrate, opusSampleRate(bitrate))
        } else {
            val bitrate = (opusBitrate(profile) * 2).coerceIn(AAC_MIN_BPS, AAC_MAX_BPS)
            VoiceEncoderConfig(VoiceCodec.HE_AAC_MP4, bitrate, 44_100)
        }
}
