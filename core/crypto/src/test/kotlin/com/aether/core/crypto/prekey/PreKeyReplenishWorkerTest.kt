package com.aether.core.crypto.prekey

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.InvalidSignatureException
import com.aether.core.crypto.identity.PersistentIdentityStore
import com.aether.core.crypto.identity.PersistentPreKeyStore
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PreKeyReplenishWorkerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun worker(api: PreKeyServerApi, attempt: Int = 0): PreKeyReplenishWorker {
        val clock = FakeClock()
        val replenisher = PreKeyReplenisher(PersistentIdentityStore.inMemory(clock), PersistentPreKeyStore.inMemory(), api, clock)
        return TestListenableWorkerBuilder<PreKeyReplenishWorker>(context)
            .setRunAttemptCount(attempt)
            .setWorkerFactory(
                object : WorkerFactory() {
                    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                        PreKeyReplenishWorker(appContext, workerParameters, replenisher)
                },
            )
            .build()
    }

    @Test
    fun successUploadsKeys() = runBlocking {
        val server = FakePreKeyServer()
        assertEquals(ListenableWorker.Result.success(), worker(server).doWork())
        assertEquals(100, server.oneTime.size)
        assertTrue(server.signed != null)
    }

    @Test
    fun networkFailureRetriesThenGivesUp() = runBlocking {
        val server = FakePreKeyServer().apply { failUploads = true }
        assertEquals(ListenableWorker.Result.retry(), worker(server).doWork())
        assertEquals(ListenableWorker.Result.failure(), worker(server, PreKeyReplenishWorker.MAX_ATTEMPTS).doWork())
    }

    @Test
    fun cryptoFailureIsTerminal() = runBlocking {
        val broken = object : PreKeyServerApi {
            override suspend fun getPreKeyStatus(): ServerPreKeyStatus = throw InvalidSignatureException("server proof")
            override suspend fun uploadPreKeys(upload: PreKeyUpload) = throw IOException("unused")
        }
        assertEquals(ListenableWorker.Result.failure(), worker(broken).doWork())
    }
}
