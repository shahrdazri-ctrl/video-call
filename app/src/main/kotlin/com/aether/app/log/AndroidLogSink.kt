package com.aether.app.log

import android.util.Log
import com.aether.core.common.log.LogSink
import com.aether.core.common.log.SafeLogger

/** Forwards already-redacted [SafeLogger] lines to Logcat. The only file allowed to touch android.util.Log. */
class AndroidLogSink : LogSink {
    override fun write(level: SafeLogger.Level, tag: String, message: String, throwable: Throwable?) {
        val t = tag.take(MAX_TAG)
        when (level) {
            SafeLogger.Level.VERBOSE -> Log.v(t, message, throwable)
            SafeLogger.Level.DEBUG -> Log.d(t, message, throwable)
            SafeLogger.Level.INFO -> Log.i(t, message, throwable)
            SafeLogger.Level.WARN -> Log.w(t, message, throwable)
            SafeLogger.Level.ERROR -> Log.e(t, message, throwable)
        }
    }

    private companion object {
        const val MAX_TAG = 23
    }
}
