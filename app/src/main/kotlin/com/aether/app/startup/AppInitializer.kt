package com.aether.app.startup

import android.content.Context
import androidx.startup.Initializer
import com.aether.app.BuildConfig
import com.aether.app.log.AndroidLogSink
import com.aether.core.common.log.SafeLogger

/**
 * AndroidX Startup entry point. It runs inside the ContentProvider phase before `Application.onCreate()`,
 * so it does only constant-time work (installing the redacting log sink). Everything heavy is deferred to
 * [DeferredInitializer], which the Application kicks off on a background dispatcher.
 */
class AppInitializer : Initializer<Unit> {
    override fun create(context: Context) {
        SafeLogger.minLevel = if (BuildConfig.DEBUG) SafeLogger.Level.DEBUG else SafeLogger.Level.WARN
        SafeLogger.install(AndroidLogSink())
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()
}
