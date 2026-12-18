package com.aether.core.sync.account

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.aether.core.common.dispatchers.SingleAetherDispatchers
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LocalDataWiperTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun write(file: File) = file.apply {
        parentFile?.mkdirs()
        writeText("secret")
    }

    @Test
    fun `erases keystore entries and every private and external app directory, then relaunches`() = runBlocking {
        val database = write(context.getDatabasePath("aether.db"))
        val wal = write(File(database.parentFile, "aether.db-wal"))
        val prefs = write(File(context.dataDir, "shared_prefs/settings.xml"))
        val dataStore = write(File(context.filesDir, "datastore/security.preferences_pb"))
        val media = write(File(context.filesDir, "media/outgoing/photo.jpg"))
        val cache = write(File(context.cacheDir, "media/chunks/0"))
        val noBackup = write(File(context.noBackupFilesDir, "crash/report.txt"))
        val external = write(File(context.getExternalFilesDir(null), "export.zip"))
        val lib = write(File(context.dataDir, "lib/libnative.so"))
        var erased = 0
        var relaunched: Context? = null
        val wiper = AndroidLocalDataWiper(
            context,
            SingleAetherDispatchers(Dispatchers.Unconfined),
            keystore = {
                erased++
                3
            },
            restart = { relaunched = it },
        )

        wiper.wipe()

        assertEquals(1, erased)
        for (file in listOf(database, wal, prefs, dataStore, media, cache, noBackup, external)) {
            assertFalse("${file.path} survived", file.exists())
        }
        assertTrue("the read-only lib link is not app data", lib.exists())
        assertSame(context, relaunched)
    }

    @Test
    fun `a keystore failure does not stop the file wipe`() = runBlocking {
        val database = write(context.getDatabasePath("aether.db"))
        var relaunched = false
        val wiper = AndroidLocalDataWiper(
            context,
            SingleAetherDispatchers(Dispatchers.Unconfined),
            keystore = { throw java.security.KeyStoreException("keystore unavailable") },
            restart = { relaunched = true },
        )
        wiper.wipe()
        assertFalse(database.exists())
        assertTrue(relaunched)
    }
}
