package com.aether.core.database

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.aether.core.common.time.FakeClock
import com.aether.core.database.security.DatabaseKeyProvider
import com.aether.core.database.security.SqlCipherOpenHelperFactory

/** Builds on-disk SQLCipher databases with a deterministic test key. */
object SqlCipherTestDatabases {
    val context: Context get() = ApplicationProvider.getApplicationContext()

    fun testKey(seed: Int = 7): ByteArray = ByteArray(DatabaseKeyProvider.KEY_SIZE_BYTES) { (it * 31 + seed).toByte() }

    fun open(name: String, key: ByteArray = testKey(), deleteFirst: Boolean = true): AetherDatabase {
        if (deleteFirst) context.deleteDatabase(name)
        // The provider must hand out a fresh copy every time: the database layer wipes what it receives.
        val provider = DatabaseKeyProvider { key.copyOf() }
        return AetherDatabaseBuilder.build(context, SqlCipherOpenHelperFactory(provider), name = name, clock = FakeClock())
    }
}
