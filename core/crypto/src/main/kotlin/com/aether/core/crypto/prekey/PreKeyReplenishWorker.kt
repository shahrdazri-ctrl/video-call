package com.aether.core.crypto.prekey

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.aether.core.common.log.SafeLogger
import com.aether.core.crypto.CryptoException
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * Phase 047 — background prekey maintenance. Network failures retry with exponential backoff;
 * cryptographic/storage failures are terminal for this run (the periodic schedule tries again later).
 */
@HiltWorker
class PreKeyReplenishWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val replenisher: PreKeyReplenisher,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        val outcome = replenisher.replenishIfNeeded()
        SafeLogger.d(TAG) { "replenish finished, didWork=${outcome.didWork}" }
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: CryptoException) {
        SafeLogger.e(TAG, e) { "prekey replenishment failed permanently" }
        Result.failure()
    } catch (e: Exception) {
        SafeLogger.w(TAG, e) { "prekey replenishment failed, attempt=$runAttemptCount" }
        if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
    }

    companion object {
        private const val TAG = "PreKeyReplenishWorker"
        const val PERIODIC_NAME = "aether.prekey.replenish.periodic"
        const val ONE_SHOT_NAME = "aether.prekey.replenish.now"
        const val MAX_ATTEMPTS = 5
        private const val PERIOD_HOURS = 12L

        private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** Twice-daily check; survives reboots and process death (WorkManager persistence). */
        fun schedulePeriodic(workManager: WorkManager) {
            val request = PeriodicWorkRequestBuilder<PreKeyReplenishWorker>(PERIOD_HOURS, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            workManager.enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** Immediate run, e.g. when the server signals low prekeys or after registration. */
        fun requestNow(workManager: WorkManager) {
            val request = OneTimeWorkRequestBuilder<PreKeyReplenishWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                .build()
            workManager.enqueueUniqueWork(ONE_SHOT_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
