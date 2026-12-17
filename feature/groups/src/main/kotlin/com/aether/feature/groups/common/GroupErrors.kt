package com.aether.feature.groups.common

import androidx.annotation.StringRes
import com.aether.core.common.log.SafeLogger
import com.aether.core.sync.groups.GroupException
import com.aether.feature.groups.R
import java.io.IOException
import kotlinx.coroutines.CancellationException

/** Maps repository failures to user-facing messages (logged without content). */
object GroupErrors {
    @StringRes
    fun messageFor(error: Throwable): Int {
        if (error is CancellationException) throw error
        SafeLogger.w(TAG, error) { "group operation failed" }
        return when (error) {
            is GroupException.PermissionDenied -> R.string.groups_error_permission
            is GroupException.Full -> R.string.groups_error_full
            is GroupException.NotFound -> R.string.groups_error_not_found
            is GroupException.Invalid -> R.string.groups_error_invalid
            is IOException -> R.string.groups_error_network
            else -> R.string.groups_error_generic
        }
    }

    private const val TAG = "Groups"
}
