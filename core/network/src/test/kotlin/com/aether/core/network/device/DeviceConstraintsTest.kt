package com.aether.core.network.device

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import com.aether.core.network.nqe.MediaClass
import com.aether.core.network.nqe.NetworkPolicy
import com.aether.core.network.nqe.NetworkProfile
import com.aether.core.network.testing.FakeConnectivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class DeviceConstraintsTest {
    private class FakeSource(saver: DataSaverState, override val lowRamDevice: Boolean) : SystemConstraintsSource {
        override val dataSaver = MutableStateFlow(saver)
        var started = false

        override fun start() {
            started = true
        }

        override fun stop() = Unit
    }

    @Test
    fun dataSaverStepsAutoDownloadsDownOneTierOnMeteredLinks() {
        val c = DeviceConstraints.evaluate(NetworkProfile.STANDARD_4G, metered = true, DataSaverState.ENABLED, lowRam = false)
        assertTrue(c.dataSaverActive)
        assertEquals(NetworkPolicy.of(NetworkProfile.CONSTRAINED_3G).media.autoDownloadMaxBytes, c.media.autoDownloadMaxBytes)
        assertFalse(c.media.shouldAutoDownload(MediaClass.IMAGE, 100 * NetworkPolicy.KB))
        assertFalse(c.ambientAnimations)
        assertEquals(DeviceConstraints.DATA_SAVER_DECODE_PX, c.maxDecodeDimensionPx)

        val wifi = DeviceConstraints.evaluate(NetworkProfile.UNLIMITED_WIFI, metered = true, DataSaverState.ENABLED, lowRam = false)
        assertFalse(wifi.media.hdMedia)
        assertFalse(wifi.media.backgroundBackup)
        assertFalse(wifi.media.shouldAutoDownload(MediaClass.VIDEO, 1))
    }

    @Test
    fun dataSaverIsIgnoredWhenExemptOrUnmetered() {
        val unmetered = DeviceConstraints.evaluate(NetworkProfile.UNLIMITED_WIFI, metered = false, DataSaverState.ENABLED, lowRam = false)
        val exempt = DeviceConstraints.evaluate(NetworkProfile.UNLIMITED_WIFI, metered = true, DataSaverState.WHITELISTED, lowRam = false)
        listOf(unmetered, exempt).forEach {
            assertFalse(it.dataSaverActive)
            assertEquals(NetworkPolicy.of(NetworkProfile.UNLIMITED_WIFI).media, it.media)
            assertTrue(it.ambientAnimations)
            assertEquals(DeviceConstraints.FULL_DECODE_PX, it.maxDecodeDimensionPx)
        }
    }

    @Test
    fun lowRamClampsDecodesAndDisablesHdAndAnimations() {
        val c = DeviceConstraints.evaluate(NetworkProfile.UNLIMITED_WIFI, metered = false, DataSaverState.DISABLED, lowRam = true)
        assertEquals(DeviceConstraints.LOW_RAM_DECODE_PX, c.maxDecodeDimensionPx)
        assertFalse(c.ambientAnimations)
        assertFalse(c.media.hdMedia)
        assertFalse(c.media.preloadStories)
        assertTrue(c.media.shouldAutoDownload(MediaClass.VIDEO, 50_000_000))
        val both = DeviceConstraints.evaluate(NetworkProfile.STANDARD_4G, metered = true, DataSaverState.ENABLED, lowRam = true)
        assertEquals(DeviceConstraints.LOW_RAM_DATA_SAVER_DECODE_PX, both.maxDecodeDimensionPx)
    }

    @Test
    fun monitorReactsToDataSaverProfileAndMetering(): Unit = runBlocking {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val source = FakeSource(DataSaverState.DISABLED, lowRamDevice = false)
        val profile = MutableStateFlow(NetworkProfile.UNLIMITED_WIFI)
        val connectivity = FakeConnectivity(FakeConnectivity.wifi(1))
        val flow = DeviceConstraintsMonitor(source, profile, connectivity).constraints(scope)
        assertTrue(source.started)
        assertTrue(flow.value.media.hdMedia)

        source.dataSaver.value = DataSaverState.ENABLED
        assertTrue("wifi is unmetered", flow.value.media.hdMedia)
        connectivity.switchTo(FakeConnectivity.cellular(2))
        profile.value = NetworkProfile.STANDARD_4G
        val saving = withTimeout(5_000) { flow.first { it.dataSaverActive } }
        assertEquals(NetworkPolicy.of(NetworkProfile.CONSTRAINED_3G).media.autoDownloadMaxBytes, saving.media.autoDownloadMaxBytes)
        source.dataSaver.value = DataSaverState.DISABLED
        assertFalse(withTimeout(5_000) { flow.first { !it.dataSaverActive } }.dataSaverActive)
        scope.cancel()
    }

    @Test
    fun androidSourceReadsRestrictBackgroundStatusAndLowRam() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val am = context.getSystemService(ActivityManager::class.java)
        shadowOf(am).setIsLowRamDevice(true)
        shadowOf(cm).setRestrictBackgroundStatus(ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED)
        val source = AndroidSystemConstraintsSource(context, cm, am)
        assertTrue(source.lowRamDevice)
        assertEquals(DataSaverState.DISABLED, source.dataSaver.value)
        source.start()
        shadowOf(cm).setRestrictBackgroundStatus(ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED)
        source.receiver.onReceive(context, Intent(ConnectivityManager.ACTION_RESTRICT_BACKGROUND_CHANGED))
        assertEquals(DataSaverState.ENABLED, source.dataSaver.value)
        shadowOf(cm).setRestrictBackgroundStatus(ConnectivityManager.RESTRICT_BACKGROUND_STATUS_WHITELISTED)
        source.refresh()
        assertEquals(DataSaverState.WHITELISTED, source.dataSaver.value)
        source.stop()
    }
}
