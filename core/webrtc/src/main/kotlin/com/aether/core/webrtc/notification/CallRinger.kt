package com.aether.core.webrtc.notification

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.aether.core.common.log.SafeLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Plays the ringtone and the heartbeat vibration for incoming calls, honouring the ringer mode
 * (silent → nothing, vibrate → haptics only). [customRingtone] lets per-chat ringtones override the default.
 */
@Singleton
class CallRinger @Inject constructor(@ApplicationContext private val context: Context) {
    private var ringtone: Ringtone? = null
    private var vibrating = false

    @Synchronized
    fun start(customRingtone: Uri? = null) {
        stop()
        val audio = context.getSystemService(AudioManager::class.java)
        val mode = audio?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
        if (mode == AudioManager.RINGER_MODE_NORMAL) playTone(customRingtone)
        if (mode != AudioManager.RINGER_MODE_SILENT) vibrate()
    }

    /** Stops sound but keeps the call ringing visually (Telecom `onSilence`, volume key). */
    @Synchronized
    fun silence() = stop()

    @Synchronized
    fun stop() {
        ringtone?.stop()
        ringtone = null
        if (vibrating) vibrator()?.cancel()
        vibrating = false
    }

    private fun playTone(custom: Uri?) {
        val uri = custom ?: RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE) ?: return
        val tone = RingtoneManager.getRingtone(context, uri) ?: return
        tone.audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) tone.isLooping = true
        try {
            tone.play()
            ringtone = tone
        } catch (e: IllegalStateException) {
            SafeLogger.w(TAG, e) { "ringtone playback failed" }
        }
    }

    private fun vibrate() {
        val vibrator = vibrator() ?: return
        if (!vibrator.hasVibrator()) return
        val effect = if (vibrator.hasAmplitudeControl()) {
            VibrationEffect.createWaveform(HeartbeatPattern.timingsMs, HeartbeatPattern.amplitudes, HeartbeatPattern.REPEAT_INDEX)
        } else {
            VibrationEffect.createWaveform(HeartbeatPattern.legacyPattern, HeartbeatPattern.REPEAT_INDEX)
        }
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build()
        @Suppress("DEPRECATION")
        vibrator.vibrate(effect, attributes)
        vibrating = true
    }

    private fun vibrator(): Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Vibrator::class.java)
    }

    private companion object {
        const val TAG = "CallRinger"
    }
}
