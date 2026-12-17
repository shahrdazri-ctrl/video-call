package com.aether.core.database

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.aether.core.common.time.Clock
import com.aether.core.database.entity.DbMetaEntity

/**
 * Lifecycle hooks that run on Room's executor thread. Uses raw SQL only (the DAOs are not usable while the
 * schema is being created or opened).
 */
internal class AetherDatabaseCallback(private val clock: Clock) : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        val now = clock.nowMillis()
        val values = ContentValues().apply {
            put("key", DbMetaEntity.KEY_CREATED_AT)
            put("value", now.toString())
            put("updated_at", now)
        }
        db.insert("db_meta", CONFLICT_REPLACE, values)
    }
}
