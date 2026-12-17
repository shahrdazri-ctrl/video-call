package com.aether.core.database

import android.content.Context
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.aether.core.common.time.FakeClock
import java.util.concurrent.Executor

/** JVM databases use the framework SQLite factory: SQLCipher's natives only ship for Android ABIs. */
object TestDatabases {
    val context: Context get() = ApplicationProvider.getApplicationContext()

    fun inMemory(clock: FakeClock = FakeClock()): AetherDatabase =
        AetherDatabaseBuilder.build(context, FrameworkSQLiteOpenHelperFactory(), name = null, clock = clock) {
            allowMainThreadQueries()
        }

    /** In-memory database that reports every executed SQL statement (N+1 detection). */
    fun inMemoryWithQueryLog(clock: FakeClock, onQuery: (String) -> Unit): AetherDatabase =
        AetherDatabaseBuilder.build(context, FrameworkSQLiteOpenHelperFactory(), name = null, clock = clock) {
            allowMainThreadQueries()
            setQueryCallback({ sql, _ -> synchronized(this@TestDatabases) { onQuery(sql) } }, Executor(Runnable::run))
        }

    fun onDisk(name: String, clock: FakeClock = FakeClock()): AetherDatabase {
        context.deleteDatabase(name)
        return AetherDatabaseBuilder.build(context, FrameworkSQLiteOpenHelperFactory(), name = name, clock = clock) {
            allowMainThreadQueries()
        }
    }
}
