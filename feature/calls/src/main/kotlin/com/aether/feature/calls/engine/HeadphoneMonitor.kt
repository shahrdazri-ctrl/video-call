package com.aether.feature.calls.engine

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.aether.core.webrtc.audio.AudioRoute
import com.aether.core.webrtc.audio.spatial.SpatialAudioOutput
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Whether stereo headphones are connected: the spatial-audio toggle of Phase 156 is only offered then, because the
 * binaural cues need one channel per ear.
 */
fun interface HeadphoneMonitor {
    fun headphonesConnected(): Flow<Boolean>

    companion object {
        /** The route a set of output device types plays through, headphones first (matches the call audio policy). */
        fun routeOf(deviceTypes: Collection<Int>): AudioRoute? = when {
            deviceTypes.any { it in BLUETOOTH_TYPES } -> AudioRoute.BLUETOOTH
            deviceTypes.any { it in WIRED_TYPES } -> AudioRoute.WIRED_HEADSET
            else -> null
        }

        fun headphones(deviceTypes: Collection<Int>): Boolean = SpatialAudioOutput.availableOn(routeOf(deviceTypes))

        private val BLUETOOTH_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
        private val WIRED_TYPES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
        )
    }
}

class AudioManagerHeadphoneMonitor @Inject constructor(@ApplicationContext private val context: Context) : HeadphoneMonitor {
    override fun headphonesConnected(): Flow<Boolean> = callbackFlow {
        val audio = context.getSystemService(AudioManager::class.java)
        fun publish() {
            val types = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
            trySend(HeadphoneMonitor.headphones(types))
        }
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = publish()
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = publish()
        }
        publish()
        audio.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        awaitClose { audio.unregisterAudioDeviceCallback(callback) }
    }.distinctUntilChanged()
}
