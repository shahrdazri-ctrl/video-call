package com.aether.app.startup

import android.content.Context
import android.os.Build
import androidx.startup.Initializer
import com.aether.app.BuildConfig
import com.aether.app.log.AndroidLogSink
import com.aether.core.common.diagnostics.AppInfo
import com.aether.core.common.diagnostics.CrashReportStore
import com.aether.core.common.diagnostics.CrashReporter
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.SystemClock
import java.io.File

/**
 * AndroidX Startup entry point. It runs inside the ContentProvider phase before `Application.onCreate()`,
 * so it does only constant-time work (installing the redacting log sink). Everything heavy is deferred to
 * [DeferredInitializer], which the Application kicks off on a background dispatcher.
 */
class AppInitializer : Initializer<Unit> {
    override fun create(context: Context) {
        SafeLogger.minLevel = if (BuildConfig.DEBUG) SafeLogger.Level.DEBUG else SafeLogger.Level.WARN
        SafeLogger.install(AndroidLogSink())
        // Phase 193: opt-in, local-only, zero-PII crash capture. Constant-time unless the app actually crashes.
        CrashReporter.install(
            store = CrashReportStore({ File(context.noBackupFilesDir, CrashReportStore.DIRECTORY_NAME) }),
            app = AppInfo(
                versionName = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE.toLong(),
                buildType = BuildConfig.BUILD_TYPE,
                sdkInt = Build.VERSION.SDK_INT,
                abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
            ),
            clock = SystemClock(),
        )
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()
}
