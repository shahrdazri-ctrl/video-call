package com.aether.feature.calls.testing

import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider

/**
 * Turns on the system "Remove animations" setting so the call screens' ambient mesh renders its static snapshot: its
 * endless frame loop would otherwise keep Compose from ever becoming idle under the test clock.
 */
fun reduceMotion() {
    val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
    Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
}
