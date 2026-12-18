package com.aether.core.crypto.prekey

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PreKeyReplenishSchedulingTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        workManager = WorkManager.getInstance(context)
    }

    @Test
    fun periodicCheckIsUniqueAndNeedsANetwork() {
        PreKeyReplenishWorker.schedulePeriodic(workManager)
        PreKeyReplenishWorker.schedulePeriodic(workManager)
        val work = workManager.getWorkInfosForUniqueWork(PreKeyReplenishWorker.PERIODIC_NAME).get().single()
        assertEquals(WorkInfo.State.ENQUEUED, work.state)
        assertEquals(NetworkType.CONNECTED, work.constraints.requiredNetworkType)
        assertTrue(work.periodicityInfo!!.repeatIntervalMillis >= 12 * 3_600_000L)
    }

    @Test
    fun requestNowReplacesAPendingOneShot() {
        PreKeyReplenishWorker.requestNow(workManager)
        val first = workManager.getWorkInfosForUniqueWork(PreKeyReplenishWorker.ONE_SHOT_NAME).get().single().id
        PreKeyReplenishWorker.requestNow(workManager)
        val infos = workManager.getWorkInfosForUniqueWork(PreKeyReplenishWorker.ONE_SHOT_NAME).get()
        val live = infos.filter { !it.state.isFinished }
        assertEquals(1, live.size)
        assertTrue(live.single().id != first)
        assertEquals(NetworkType.CONNECTED, live.single().constraints.requiredNetworkType)
    }
}
