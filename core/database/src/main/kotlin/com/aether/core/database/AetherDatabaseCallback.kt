package com.aether.core.database

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.aether.core.common.time.Clock
import com.aether.core.database.entity.DbMetaEntity
import com.aether.core.database.search.MessageFts5Schema
import com.aether.core.database.search.SearchEngineKind

/**
 * Lifecycle hooks that run on Room's executor thread. Uses raw SQL only (the DAOs are not usable while the
 * schema is being created or opened).
 */
internal class AetherDatabaseCallback(private val clock: Clock) : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        putMeta(db, DbMetaEntity.KEY_CREATED_AT, clock.nowMillis().toString())
    }

    /** Installs the FTS5 search index + sync triggers (idempotent) and records which engine is active. */
    override fun onOpen(db: SupportSQLiteDatabase) {
        db.beginTransaction()
        try {
            val engine = if (MessageFts5Schema.install(db)) SearchEngineKind.FTS5 else SearchEngineKind.FTS4
            if (readMeta(db, DbMetaEntity.KEY_SEARCH_ENGINE) != engine.name) {
                putMeta(db, DbMetaEntity.KEY_SEARCH_ENGINE, engine.name)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Room drops only the tables it knows; the FTS5 index must go too or it would point at dead rowids. */
    override fun onDestructiveMigration(db: SupportSQLiteDatabase) {
        MessageFts5Schema.drop(db)
    }

    private fun readMeta(db: SupportSQLiteDatabase, key: String): String? =
        db.query("SELECT value FROM db_meta WHERE `key` = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun putMeta(db: SupportSQLiteDatabase, key: String, value: String) {
        val values = ContentValues().apply {
            put("key", key)
            put("value", value)
            put("updated_at", clock.nowMillis())
        }
        db.insert("db_meta", CONFLICT_REPLACE, values)
    }
}
