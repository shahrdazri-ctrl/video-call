package com.aether.app.debug

import android.content.Context
import android.os.Debug
import android.os.Handler
import android.os.Looper
import androidx.startup.Initializer
import com.aether.app.startup.AppInitializer
import com.aether.core.common.log.SafeLogger

/**
 * Phase 190 — debug-only StrictMode policies and the main-thread [AnrWatchdog]. Registered through the debug
 * manifest, so release builds contain neither.
 */
class DebugDiagnosticsInitializer : Initializer<AnrWatchdog> {
    override fun create(context: Context): AnrWatchdog {
        StrictModePolicies.install()
        val main = Handler(Looper.getMainLooper())
        return AnrWatchdog(
            mainThread = Looper.getMainLooper().thread,
            postToMain = { main.post(it) },
            onBlocked = { error ->
                ViolationLog.record(ANR_TYPE, error.stackTrace)
                SafeLogger.e(TAG, error) { "main thread blocked for at least ${error.blockedForMs} ms" }
            },
            debuggerAttached = Debug::isDebuggerConnected,
        ).also(AnrWatchdog::start)
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = listOf(AppInitializer::class.java)

    companion object {
        const val ANR_TYPE = "MainThreadBlocked"
        private const val TAG = "AnrWatchdog"
    }
}
