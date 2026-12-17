package com.aether.feature.settings.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.aether.core.database.prefs.BackupMethod
import com.aether.core.database.prefs.BackupPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BackupSchedulerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    private fun periodic(): List<WorkInfo> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(WorkManagerBackupScheduler.PERIODIC_WORK).get()

    @Test
    fun periodicJobUsesUnmeteredAndChargingConstraintsAndIsCancelledWhenOff() {
        val scheduler = WorkManagerBackupScheduler(context)
        scheduler.apply(BackupPreferences(method = BackupMethod.RecoveryKey, wifiOnly = true, requireCharging = true))
        val info = periodic().single()
        assertEquals(WorkInfo.State.ENQUEUED, info.state)
        assertEquals(NetworkType.UNMETERED, info.constraints.requiredNetworkType)
        assertTrue(info.constraints.requiresCharging())

        scheduler.apply(BackupPreferences(method = BackupMethod.None))
        assertEquals(WorkInfo.State.CANCELLED, periodic().single().state)
    }
}
