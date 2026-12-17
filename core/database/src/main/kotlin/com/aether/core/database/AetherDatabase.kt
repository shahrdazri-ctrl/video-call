package com.aether.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.aether.core.database.converter.CoreConverters
import com.aether.core.database.dao.DbMetaDao
import com.aether.core.database.entity.DbMetaEntity

/**
 * The single encrypted local source of truth (law 2). Schema JSON is exported to `core/database/schemas`
 * and every version bump must ship a [androidx.room.migration.Migration] covered by `MigrationTestHelper`.
 */
@Database(
    entities = [
        DbMetaEntity::class,
    ],
    version = AetherDatabase.VERSION,
    exportSchema = true,
)
@TypeConverters(CoreConverters::class)
abstract class AetherDatabase : RoomDatabase() {
    abstract fun dbMetaDao(): DbMetaDao

    companion object {
        const val VERSION = 1
    }
}
