package com.aether.core.network.heartbeat

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AndroidDozeMonitorTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val power = shadowOf(app.getSystemService(PowerManager::class.java))

    private fun idleReceivers() =
        shadowOf(app).registeredReceivers.count { it.intentFilter.hasAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED) }

    private fun broadcast() {
        app.sendBroadcast(Intent(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun followsDeviceIdleModeWhileStarted() {
        power.setIsDeviceIdleMode(false)
        val monitor = AndroidDozeMonitor(app)
        assertFalse(monitor.dozing.value)

        power.setIsDeviceIdleMode(true)
        monitor.start()
        assertTrue("start re-reads the current mode", monitor.dozing.value)
        monitor.start()
        assertEquals("a second start registers nothing", 1, idleReceivers())

        power.setIsDeviceIdleMode(false)
        broadcast()
        assertFalse(monitor.dozing.value)

        monitor.stop()
        monitor.stop()
        power.setIsDeviceIdleMode(true)
        broadcast()
        assertFalse("no updates once stopped", monitor.dozing.value)
        assertEquals(0, idleReceivers())
    }
}
