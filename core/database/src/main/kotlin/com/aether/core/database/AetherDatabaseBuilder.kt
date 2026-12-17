package com.aether.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.aether.core.common.time.Clock
import com.aether.core.common.time.SystemClock

/**
 * Builds [AetherDatabase] with the mandatory configuration: WAL journaling (concurrent readers while the
 * sync engine writes), foreign keys enforced on every connection, and the lifecycle callback.
 *
 * Production passes [com.aether.core.database.security.SqlCipherOpenHelperFactory]; JVM tests pass the
 * framework factory because SQLCipher's natives only exist for Android ABIs.
 */
object AetherDatabaseBuilder {
    const val DATABASE_NAME = "aether.db"

    /**
     * @param name database file name, or `null` for a private in-memory database (tests).
     * @param configure extra builder tweaks (e.g. `allowMainThreadQueries()` in tests, migrations).
     */
    fun build(
        context: Context,
        openHelperFactory: SupportSQLiteOpenHelper.Factory,
        name: String? = DATABASE_NAME,
        clock: Clock = SystemClock(),
        configure: RoomDatabase.Builder<AetherDatabase>.() -> Unit = {},
    ): AetherDatabase {
        val builder = if (name == null) {
            Room.inMemoryDatabaseBuilder(context, AetherDatabase::class.java)
        } else {
            Room.databaseBuilder(context, AetherDatabase::class.java, name)
        }
        return builder
            .openHelperFactory(ForeignKeyEnforcingOpenHelperFactory(openHelperFactory))
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .addCallback(AetherDatabaseCallback(clock))
            .apply { AetherMigrations.ALL.forEach { addMigrations(it) } }
            .apply(configure)
            .build()
    }
}
