package com.aether.core.sync.stories

import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Background duties of stories while the account is registered: resume interrupted publications, sweep expired
 * stories right when the next one expires (re-checked at least hourly), and keep the low-bandwidth prefetch queue
 * moving ([StoryPrefetcher], Phase 162).
 */
class StoryRuntime(
    private val repository: StoryRepository,
    private val prefetcher: StoryPrefetcher?,
    private val clock: Clock,
) {
    fun start(scope: CoroutineScope): Job = scope.launch {
        prefetcher?.start(this)
        while (isActive) {
            val waiting = try {
                repository.sweep()
                repository.resumeUnpublished()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SafeLogger.w(TAG, e) { "story maintenance failed" }
                1
            }
            delay(nextWakeMillis(repository.nextExpiry()?.toEpochMilli(), clock.nowMillis(), waiting > 0))
        }
    }

    companion object {
        private const val TAG = "StoryRuntime"
        const val MIN_WAIT_MILLIS = 1_000L
        const val RETRY_WAIT_MILLIS = 5 * 60_000L
        const val MAX_WAIT_MILLIS = 60 * 60_000L

        /** Sleep until the next expiry, but never longer than the retry (pending uploads) or the hourly re-check. */
        fun nextWakeMillis(nextExpiry: Long?, now: Long, uploadsPending: Boolean): Long {
            val cap = if (uploadsPending) RETRY_WAIT_MILLIS else MAX_WAIT_MILLIS
            val untilExpiry = nextExpiry?.let { it - now } ?: cap
            return untilExpiry.coerceIn(MIN_WAIT_MILLIS, cap)
        }
    }
}
