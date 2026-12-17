package com.aether.core.designsystem.motion

import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReducedMotionSettingsTest {

    @Test
    fun readsAnimatorDurationScaleFromGlobalSettings() {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        assertEquals(0f, ReducedMotion.readAnimatorDurationScale(resolver))
        assertTrue(AetherMotionScheme(ReducedMotion.readAnimatorDurationScale(resolver)).reducedMotion)
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1.5f)
        assertEquals(1.5f, ReducedMotion.readAnimatorDurationScale(resolver))
    }
}
