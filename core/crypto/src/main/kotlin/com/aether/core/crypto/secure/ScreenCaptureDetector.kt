package com.aether.core.crypto.secure

import android.app.Activity
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.io.Closeable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Phase 055 — screenshot detection via `Activity.ScreenCaptureCallback` (API 34+). Below 34 there is no
 * privacy-respecting detection API, so registration is a no-op (FLAG_SECURE still blocks capture).
 */
object ScreenCaptureDetector {
    fun isSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    /** Registers [onCaptured]; returns a handle that unregisters on close, or null when unsupported. */
    fun register(activity: Activity, onCaptured: () -> Unit): Closeable? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) registerApi34(activity, onCaptured) else null

    /** Emits each time the user captures the screen while [activity] is visible. */
    fun captures(activity: Activity): Flow<Unit> = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        emptyFlow()
    } else {
        callbackFlow {
            val handle = registerApi34(activity) { trySend(Unit) }
            awaitClose { handle.close() }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun registerApi34(activity: Activity, onCaptured: () -> Unit): Closeable {
        val callback = Activity.ScreenCaptureCallback { onCaptured() }
        activity.registerScreenCaptureCallback(ContextCompat.getMainExecutor(activity), callback)
        return Closeable { activity.unregisterScreenCaptureCallback(callback) }
    }
}
