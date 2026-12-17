package com.aether.core.media.playback

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import com.aether.core.common.log.SafeLogger

/** Where voice audio is played. */
enum class AudioRoute { SPEAKER, EARPIECE, HEADSET }

/** Pure routing decision: ear-to-phone switches to the earpiece unless a headset/Bluetooth device is connected. */
object ProximityRoutingPolicy {
    fun route(isNear: Boolean, headsetConnected: Boolean): AudioRoute = when {
        headsetConnected -> AudioRoute.HEADSET
        isNear -> AudioRoute.EARPIECE
        else -> AudioRoute.SPEAKER
    }

    /** Sensors report distance in cm; "near" is below the sensor's max range (many sensors are binary). */
    fun isNear(distanceCm: Float, maxRangeCm: Float): Boolean = distanceCm < minOf(NEAR_CM, maxRangeCm)

    private const val NEAR_CM = 5f
}

/**
 * Listens to the proximity sensor while voice notes play: near → earpiece (communication mode + screen-off wake lock
 * so the cheek cannot press buttons), far → loudspeaker. [onRoute] lets the player switch audio attributes.
 */
class ProximityAudioRouter(context: Context, private val onRoute: (AudioRoute) -> Unit) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val sensor: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_PROXIMITY)
    private var wakeLock: PowerManager.WakeLock? = null
    private var route = AudioRoute.SPEAKER
    private var active = false

    fun start() {
        if (active || sensor == null) return
        active = true
        sensors?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        apply(ProximityRoutingPolicy.route(isNear = false, headsetConnected = headsetConnected()))
    }

    fun stop() {
        if (!active) return
        active = false
        sensors?.unregisterListener(this)
        apply(AudioRoute.SPEAKER)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val s = sensor ?: return
        val near = ProximityRoutingPolicy.isNear(event.values.firstOrNull() ?: s.maximumRange, s.maximumRange)
        apply(ProximityRoutingPolicy.route(near, headsetConnected()))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun apply(next: AudioRoute) {
        if (next == route) return
        route = next
        when (next) {
            AudioRoute.EARPIECE -> {
                audio?.mode = AudioManager.MODE_IN_COMMUNICATION
                routeToEarpiece(true)
                acquireScreenOff()
            }
            AudioRoute.SPEAKER, AudioRoute.HEADSET -> {
                routeToEarpiece(false)
                audio?.mode = AudioManager.MODE_NORMAL
                releaseScreenOff()
            }
        }
        SafeLogger.d(TAG) { "voice route → $next" }
        onRoute(next)
    }

    @Suppress("DEPRECATION")
    private fun routeToEarpiece(earpiece: Boolean) {
        val am = audio ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (earpiece) {
                am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                    ?.let(am::setCommunicationDevice)
            } else {
                am.clearCommunicationDevice()
            }
        } else {
            am.isSpeakerphoneOn = !earpiece
        }
    }

    private fun headsetConnected(): Boolean {
        val devices = audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) ?: return false
        return devices.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireScreenOff() {
        val pm = power ?: return
        if (!pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) return
        val lock = wakeLock ?: pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "aether:voice-proximity").also { wakeLock = it }
        if (!lock.isHeld) lock.acquire(MAX_WAKE_MS)
    }

    private fun releaseScreenOff() {
        wakeLock?.takeIf { it.isHeld }?.release()
    }

    private companion object {
        const val TAG = "ProximityRouter"
        const val MAX_WAKE_MS = 10 * 60 * 1000L
    }
}
