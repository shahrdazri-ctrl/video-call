package com.aether.app.debug

import android.os.Build
import android.os.StrictMode
import android.os.strictmode.Violation
import androidx.annotation.RequiresApi
import com.aether.core.common.log.SafeLogger
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Phase 190 — StrictMode for debug builds. The thread policy flags disk reads/writes, network and slow calls on the
 * main thread; the VM policy flags leaked SQLite cursors, unclosed closeables, leaked activities/registrations,
 * cleartext sockets and file-URI exposure. Violations are collected in [ViolationLog] and logged through
 * [SafeLogger]; instrumentation tests assert that none originate from Aether code.
 */
object StrictModePolicies {
    private const val TAG = "StrictMode"

    fun threadPolicy(executor: Executor = listenerExecutor): StrictMode.ThreadPolicy = StrictMode.ThreadPolicy.Builder()
        .detectDiskReads()
        .detectDiskWrites()
        .detectNetwork()
        .detectCustomSlowCalls()
        .detectResourceMismatches()
        .detectUnbufferedIo()
        .apply { penalize(executor) }
        .build()

    fun vmPolicy(executor: Executor = listenerExecutor): StrictMode.VmPolicy = StrictMode.VmPolicy.Builder()
        .detectLeakedSqlLiteObjects()
        .detectLeakedClosableObjects()
        .detectActivityLeaks()
        .detectLeakedRegistrationObjects()
        .detectFileUriExposure()
        .detectCleartextNetwork()
        .detectContentUriWithoutPermission()
        .apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) detectCredentialProtectedWhileLocked()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                detectIncorrectContextUse()
                detectUnsafeIntentLaunch()
            }
            penalize(executor)
        }
        .build()

    /** Installs both policies; must run on the main thread (thread policies are per-thread). */
    fun install() {
        StrictMode.setThreadPolicy(threadPolicy())
        StrictMode.setVmPolicy(vmPolicy())
    }

    private val listenerExecutor: Executor by lazy { Executors.newSingleThreadExecutor { Thread(it, "aether-strictmode") } }

    private fun StrictMode.ThreadPolicy.Builder.penalize(executor: Executor) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) penaltyListener(executor, ::onViolation) else penaltyLog()
    }

    private fun StrictMode.VmPolicy.Builder.penalize(executor: Executor) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) penaltyListener(executor, ::onViolation) else penaltyLog()
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun onViolation(violation: Violation) {
        val record = ViolationLog.record(violation.javaClass.simpleName, violation.stackTrace)
        if (record.fromAetherCode) {
            SafeLogger.w(TAG, violation) { "StrictMode ${record.type} in Aether code" }
        } else {
            SafeLogger.d(TAG) { "StrictMode ${record.type} in a dependency" }
        }
    }
}

/** Collected StrictMode / ANR findings for the current process (debug builds only). */
object ViolationLog {
    data class Record(val type: String, val topFrame: String, val fromAetherCode: Boolean)

    private val records = CopyOnWriteArrayList<Record>()

    fun record(type: String, stack: Array<StackTraceElement>): Record {
        val origin = stack.firstOrNull { isAetherFrame(it) }
        val record = Record(type, (origin ?: stack.firstOrNull())?.toString().orEmpty(), origin != null)
        records += record
        return record
    }

    /** Violations whose stack passes through Aether code (excluding this diagnostics package itself). */
    fun fromAetherCode(): List<Record> = records.filter { it.fromAetherCode }

    fun all(): List<Record> = records.toList()

    fun clear() = records.clear()

    internal fun isAetherFrame(frame: StackTraceElement): Boolean =
        frame.className.startsWith("com.aether.") && !frame.className.startsWith("com.aether.app.debug.")
}
