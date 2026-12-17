package com.aether.app.debug

import android.app.Application
import android.os.StrictMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class StrictModePoliciesTest {
    @After
    fun tearDown() {
        StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.LAX)
        StrictMode.setVmPolicy(StrictMode.VmPolicy.LAX)
        ViolationLog.clear()
    }

    @Test
    fun installEnablesThreadAndVmPolicies() {
        StrictModePolicies.install()

        assertNotEquals(StrictMode.ThreadPolicy.LAX.toString(), StrictMode.getThreadPolicy().toString())
        assertNotEquals(StrictMode.VmPolicy.LAX.toString(), StrictMode.getVmPolicy().toString())
    }

    @Test
    fun violationsAreAttributedToAetherCodeOnlyThroughAetherFrames() {
        val dependency = arrayOf(
            StackTraceElement("android.database.sqlite.SQLiteDatabase", "open", null, 1),
            StackTraceElement("androidx.datastore.core.SingleProcessDataStore", "readData", null, 1),
        )
        val ours = arrayOf(
            StackTraceElement("java.io.FileInputStream", "<init>", null, 1),
            StackTraceElement("com.aether.core.database.AetherDatabase", "open", null, 42),
        )
        val diagnostics = arrayOf(StackTraceElement("com.aether.app.debug.StrictModePolicies", "install", null, 1))

        assertFalse(ViolationLog.record("DiskReadViolation", dependency).fromAetherCode)
        val record = ViolationLog.record("DiskReadViolation", ours)
        assertTrue(record.fromAetherCode)
        assertTrue(record.topFrame.startsWith("com.aether.core.database.AetherDatabase.open"))
        assertFalse(ViolationLog.record("DiskWriteViolation", diagnostics).fromAetherCode)
        assertEquals(listOf(record), ViolationLog.fromAetherCode())
        assertEquals(3, ViolationLog.all().size)
    }
}
