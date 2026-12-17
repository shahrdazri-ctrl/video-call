package com.aether.feature.settings.backup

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
import com.aether.core.database.prefs.BackupPreferences
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/** Schedules the incremental backup job. Separate from WorkManager so the coordinator is testable. */
interface BackupScheduler {
    /** (Re)schedules the periodic job for [prefs], or cancels it when backups are off. */
    fun apply(prefs: BackupPreferences)

    /** One immediate run on any network (user tapped "Back up now"). */
    fun runNow()
}

/** Pure description of the job constraints. */
data class BackupConstraints(val unmeteredOnly: Boolean, val requiresCharging: Boolean, val periodDays: Long) {
    fun toWorkConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(if (unmeteredOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .setRequiresCharging(requiresCharging)
        .setRequiresBatteryNotLow(true)
        .build()

    companion object {
        fun of(prefs: BackupPreferences) = BackupConstraints(prefs.wifiOnly, prefs.requireCharging, prefs.frequency.days)
    }
}

class WorkManagerBackupScheduler @Inject constructor(@ApplicationContext private val context: Context) : BackupScheduler {
    private val workManager: WorkManager get() = WorkManager.getInstance(context)

    override fun apply(prefs: BackupPreferences) {
        if (!prefs.enabled) {
            workManager.cancelUniqueWork(PERIODIC_WORK)
            workManager.cancelUniqueWork(NOW_WORK)
            return
        }
        val spec = BackupConstraints.of(prefs)
        val request = PeriodicWorkRequestBuilder<BackupWorker>(spec.periodDays, TimeUnit.DAYS)
            .setConstraints(spec.toWorkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
            .addTag(TAG)
            .build()
        workManager.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    override fun runNow() {
        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
            .addTag(TAG)
            .build()
        workManager.enqueueUniqueWork(NOW_WORK, ExistingWorkPolicy.KEEP, request)
    }

    companion object {
        const val PERIODIC_WORK = "aether.backup.periodic"
        const val NOW_WORK = "aether.backup.now"
        const val TAG = "aether-backup"
        private const val BACKOFF_MINUTES = 30L
    }
}

/** Runs one incremental backup. Requires `:app` to install `HiltWorkerFactory` as the WorkManager factory. */
@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val coordinator: BackupCoordinator,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = when (coordinator.runBackup()) {
        BackupOutcome.Succeeded, BackupOutcome.NotConfigured -> Result.success()
        BackupOutcome.Failed -> if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
    }

    private companion object {
        const val MAX_ATTEMPTS = 5
    }
}
