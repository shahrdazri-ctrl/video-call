package com.aether.app.platform.share

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds the one share waiting for its target conversation. It lives in memory only (shared URIs carry a temporary
 * read grant that does not survive the task anyway) and is cleared as soon as it is delivered or abandoned.
 */
@Singleton
class PendingShareStore @Inject constructor() {
    private val pending = MutableStateFlow<SharedContent?>(null)
    val content: StateFlow<SharedContent?> = pending.asStateFlow()

    fun put(content: SharedContent) {
        pending.value = content
    }

    /** Takes the pending share if it is still [expected] (a newer share is never consumed by an older screen). */
    fun take(expected: SharedContent): Boolean = pending.compareAndSet(expected, null)

    fun clear() {
        pending.value = null
    }
}
