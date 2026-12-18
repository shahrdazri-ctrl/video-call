package com.aether.core.sync.push

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Without Firebase configuration or a UnifiedPush distributor both transports report unavailable and stay inert. */
@RunWith(RobolectricTestRunner::class)
class PushProvidersTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun fcmIsUnavailableWithoutFirebaseConfiguration(): Unit = runBlocking {
        val fcm = FcmPushProvider(context)
        assertEquals(PushKind.FCM, fcm.kind)
        assertFalse(fcm.isAvailable())
        assertNull(fcm.register())
        fcm.unregister()
    }

    @Test
    fun unifiedPushIsUnavailableWithoutADistributor(): Unit = runBlocking {
        val up = UnifiedPushProvider(context)
        assertEquals(PushKind.UNIFIED_PUSH, up.kind)
        assertFalse(up.isAvailable())
        assertNull(up.register())
    }
}
