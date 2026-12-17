package com.aether.app.debug

import android.content.Context
import androidx.startup.Initializer
import com.aether.app.startup.AppInitializer
import leakcanary.LeakCanary

/**
 * Phase 185 — debug-only LeakCanary configuration. LeakCanary installs itself through its own ContentProvider;
 * this initializer only tightens the policy and routes its log output through [SafeSharkLogger] so leak traces
 * (which can quote field values) pass the same redaction rules as every other log line.
 */
class LeakDiagnosticsInitializer : Initializer<Unit> {
    override fun create(context: Context) {
        SafeSharkLogger.install()
        LeakCanary.config = LeakCanary.config.copy(retainedVisibleThreshold = RETAINED_VISIBLE_THRESHOLD)
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = listOf(AppInitializer::class.java)

    private companion object {
        /** Dump the heap as soon as one object is retained while the app is visible: the budget is zero leaks. */
        const val RETAINED_VISIBLE_THRESHOLD = 1
    }
}
