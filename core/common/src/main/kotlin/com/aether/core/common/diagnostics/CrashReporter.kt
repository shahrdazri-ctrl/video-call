package com.aether.core.common.diagnostics

import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import java.util.UUID

/**
 * Phase 193 — uncaught-exception hook. When the user has opted in, the crash is reduced to a zero-PII
 * [CrashReport] and stored locally; the previous handler (the platform's, which ends the process) always runs
 * afterwards. Reporting can never crash the crash path: every failure is swallowed.
 */
class CrashReporter(
    private val store: CrashReportStore,
    private val app: AppInfo,
    private val clock: Clock,
    private val previous: Thread.UncaughtExceptionHandler?,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : Thread.UncaughtExceptionHandler {

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        try {
            record(thread.name, throwable)
        } catch (@Suppress("TooGenericExceptionCaught") failure: Throwable) {
            SafeLogger.w(TAG, failure) { "crash report could not be stored" }
        } finally {
            previous?.uncaughtException(thread, throwable)
        }
    }

    /** Stores a report for [throwable] if opted in; returns the report that was stored, or null. */
    fun record(threadName: String, throwable: Throwable): CrashReport? {
        if (!store.isOptedIn()) return null
        val report = CrashReportFactory.create(newId(), throwable, threadName, clock.nowMillis(), app)
        return report.takeIf { store.save(it) }
    }

    companion object {
        private const val TAG = "CrashReporter"

        /** Chains a [CrashReporter] in front of the current default handler. */
        fun install(store: CrashReportStore, app: AppInfo, clock: Clock): CrashReporter =
            CrashReporter(store, app, clock, Thread.getDefaultUncaughtExceptionHandler()).also(Thread::setDefaultUncaughtExceptionHandler)
    }
}
