package com.aether.core.database

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.aether.core.common.log.SafeLogger

/**
 * Wraps any [SupportSQLiteOpenHelper.Factory] (SQLCipher in production, framework SQLite in JVM tests) so
 * that `PRAGMA foreign_keys` is enabled in `onConfigure` — before Room creates, migrates or opens the schema,
 * and for every connection of the WAL pool (SQLite disables foreign keys by default per connection).
 *
 * It also replaces the default corruption policy. The stock `onCorruption` deletes the database file; for an
 * encrypted store a wrong or temporarily unavailable key looks exactly like corruption, so auto-deleting would wipe
 * the user's entire history. The file is kept and the error propagates to the caller, which can retry with the
 * correct key or restore from the encrypted backup (Phase 057).
 */
class ForeignKeyEnforcingOpenHelperFactory(
    private val delegate: SupportSQLiteOpenHelper.Factory,
) : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
        val wrapped = SupportSQLiteOpenHelper.Configuration.builder(configuration.context)
            .name(configuration.name)
            .callback(ForeignKeyCallback(configuration.callback))
            .noBackupDirectory(configuration.useNoBackupDirectory)
            .allowDataLossOnRecovery(configuration.allowDataLossOnRecovery)
            .build()
        return delegate.create(wrapped)
    }
}

private class ForeignKeyCallback(
    private val delegate: SupportSQLiteOpenHelper.Callback,
) : SupportSQLiteOpenHelper.Callback(delegate.version) {
    override fun onConfigure(db: SupportSQLiteDatabase) {
        delegate.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SupportSQLiteDatabase) = delegate.onCreate(db)

    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = delegate.onUpgrade(db, oldVersion, newVersion)

    override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
        delegate.onDowngrade(db, oldVersion, newVersion)

    override fun onOpen(db: SupportSQLiteDatabase) = delegate.onOpen(db)

    override fun onCorruption(db: SupportSQLiteDatabase) {
        SafeLogger.e(TAG) { "database reported corruption or an invalid key; keeping the file for recovery" }
    }

    private companion object {
        const val TAG = "AetherDatabase"
    }
}
