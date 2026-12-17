package com.aether.core.sync.chat

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.database.dao.MessageDao
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.withContext

/**
 * Phase 102 — disappearing messages. Timers start when a message is read (`MessageDao.startDisappearingTimers`);
 * [sweep] hard-deletes every row past `expires_at` (children cascade) and shreds its decrypted media files, then
 * re-arms [ExpirationSweepWorker] for the next expiry.
 */
class ExpirationScheduler(
    private val messages: MessageDao,
    private val shredder: SecureFileShredder,
    private val timer: WorkTimer,
    private val clock: Clock,
    private val dispatchers: AetherDispatchers,
) {
    suspend fun rearm() {
        val next = withContext(dispatchers.io) { messages.nextExpiry() } ?: return
        timer.armAt(WORK_NAME, next.toEpochMilli() - clock.nowMillis()) { delay ->
            OneTimeWorkRequestBuilder<ExpirationSweepWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS).addTag(WORK_NAME).build()
        }
    }

    /** Purges expired rows; returns the number of deleted messages. */
    suspend fun sweep(): Int {
        val purge = withContext(dispatchers.io) { messages.purgeExpired(Instant.ofEpochMilli(clock.nowMillis())) }
        val shredded = shredder.shred(purge.localFiles)
        SafeLogger.d(TAG) { "expired ${purge.deletedMessages} messages, shredded $shredded files" }
        rearm()
        return purge.deletedMessages
    }

    companion object {
        const val WORK_NAME = "aether.chat.expiration-sweep"
        private const val TAG = "ExpirationSweep"
    }
}

@HiltWorker
class ExpirationSweepWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val scheduler: ExpirationScheduler,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        scheduler.sweep()
        return Result.success()
    }
}
