package com.aether.core.webrtc.audio

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AudioSwitchRoutingTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        val pm = shadowOf(context.packageManager)
        pm.setSystemFeature(PackageManager.FEATURE_AUDIO_OUTPUT, true)
        pm.setSystemFeature(PackageManager.FEATURE_TELEPHONY, true)
        val devices = listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
            .map { AudioDeviceInfoBuilder.newBuilder().setType(it).build() }
        shadowOf(context.getSystemService(AudioManager::class.java)).setOutputDevices(devices)
    }

    @Test
    fun discoversDevicesSelectsSpeakerAndResetsOnStop() {
        val routing = AudioSwitchRouting(context)
        routing.start()
        routing.start()
        ShadowLooper.idleMainLooper()
        val discovered = routing.state.value
        assertTrue(AudioRoute.SPEAKER in discovered.available)

        routing.select(AudioRoute.SPEAKER)
        routing.activate()
        ShadowLooper.idleMainLooper()
        assertEquals(AudioRoute.SPEAKER, routing.state.value.selected)
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, context.getSystemService(AudioManager::class.java).mode)

        routing.stop()
        ShadowLooper.idleMainLooper()
        assertEquals(AudioRouteState.EMPTY, routing.state.value)
        routing.select(AudioRoute.EARPIECE)
        routing.activate()
    }

    @Test
    fun callsFromWorkerThreadsArePostedToMain() {
        val routing = AudioSwitchRouting(context)
        val worker = Thread { routing.start() }
        worker.start()
        worker.join()
        assertEquals(AudioRouteState.EMPTY, routing.state.value)
        ShadowLooper.idleMainLooper()
        ShadowLooper.idleMainLooper()
        assertTrue(routing.state.value.available.isNotEmpty())
        routing.stop()
    }
}
