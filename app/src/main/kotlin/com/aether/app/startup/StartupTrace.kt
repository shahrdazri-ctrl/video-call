package com.aether.app.startup

import android.os.SystemClock
import com.aether.core.common.log.SafeLogger

/**
 * Measures main-thread cost of `Application.onCreate()` (budget: 30 ms) and of each deferred
 * initializer, so regressions are visible in Logcat and in the startup benchmark (Phase 182).
 */
object StartupTrace {
    const val ON_CREATE_BUDGET_MS = 30L

    @Volatile
    var lastOnCreateMillis: Long = -1
        private set

    inline fun <T> measureOnCreate(block: () -> T): T {
        val start = SystemClock.elapsedRealtime()
        val result = block()
        record(SystemClock.elapsedRealtime() - start)
        return result
    }

    fun record(elapsed: Long) {
        lastOnCreateMillis = elapsed
        if (elapsed > ON_CREATE_BUDGET_MS) {
            SafeLogger.w(TAG) { "Application.onCreate took ${elapsed}ms (budget ${ON_CREATE_BUDGET_MS}ms)" }
        } else {
            SafeLogger.i(TAG) { "Application.onCreate ${elapsed}ms" }
        }
    }

    inline fun <T> measureStep(name: String, block: () -> T): T {
        val start = SystemClock.elapsedRealtime()
        return block().also { SafeLogger.d(TAG) { "init[$name] ${SystemClock.elapsedRealtime() - start}ms" } }
    }

    const val TAG = "AetherStartup"
}
