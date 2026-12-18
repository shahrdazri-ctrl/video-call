package com.aether.core.database.security

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * The SQLCipher helper must not touch the native library or the Keystore-backed key until the first real database
 * access. On the host JVM `libsqlcipher.so` does not exist, which makes the deferral observable.
 */
class SqlCipherOpenHelperFactoryTest {
    private var keyLoads = 0
    private val provider = DatabaseKeyProvider {
        keyLoads++
        ByteArray(DatabaseKeyProvider.KEY_SIZE_BYTES)
    }

    private val configuration = SupportSQLiteOpenHelper.Configuration.builder(mockk<Context>(relaxed = true))
        .name("aether.db")
        .callback(
            object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) = Unit

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            },
        )
        .build()

    @Test
    fun `creating, configuring and closing the helper loads neither the library nor the key`() {
        val helper = SqlCipherOpenHelperFactory(provider).create(configuration)
        assertEquals("aether.db", helper.databaseName)
        helper.setWriteAheadLoggingEnabled(true)
        helper.setWriteAheadLoggingEnabled(false)
        helper.close()
        helper.close()
        assertEquals(0, keyLoads)
    }

    @Test
    fun `the first access loads the native library before asking for the key`() {
        val helper = SqlCipherOpenHelperFactory(provider).create(configuration)
        assertThrows<UnsatisfiedLinkError> { helper.writableDatabase }
        assertThrows<UnsatisfiedLinkError> { helper.readableDatabase }
        assertThrows<UnsatisfiedLinkError> { SqlCipherLibrary.ensureLoaded() }
        assertEquals(0, keyLoads, "no key is unwrapped when the database cannot be opened")
    }
}
