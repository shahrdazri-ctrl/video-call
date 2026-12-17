package com.aether.app.debug

import com.aether.core.common.log.SafeLogger
import shark.SharkLog

/** Bridges LeakCanary's [SharkLog] into [SafeLogger], so heap-analysis output is redacted like any other line. */
object SafeSharkLogger : SharkLog.Logger {
    const val TAG = "LeakCanary"

    fun install() {
        SharkLog.logger = this
    }

    override fun d(message: String) {
        SafeLogger.d(TAG) { message }
    }

    override fun d(throwable: Throwable, message: String) {
        SafeLogger.w(TAG, throwable) { message }
    }
}
