package com.aether.core.database.security

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.aether.core.common.useAndWipe
import com.aether.core.common.wipe
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * SQLCipher 4 open-helper factory whose key is fetched lazily from [DatabaseKeyProvider].
 *
 * Room creates its open helper while the database object is built (possibly during Hilt injection on the
 * main thread), but the key may require a blocking Keystore unwrap. The returned helper therefore defers
 * both native-library loading and key retrieval until the first `writableDatabase` / `readableDatabase`
 * call, which Room only performs on its query executors.
 */
class SqlCipherOpenHelperFactory(private val keyProvider: DatabaseKeyProvider) : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper =
        LazyKeyedOpenHelper(configuration, keyProvider)
}

private class LazyKeyedOpenHelper(
    private val configuration: SupportSQLiteOpenHelper.Configuration,
    private val keyProvider: DatabaseKeyProvider,
) : SupportSQLiteOpenHelper {
    private val lock = Any()

    @Volatile
    private var delegate: SupportSQLiteOpenHelper? = null
    private var keyLiteral: ByteArray? = null
    private var writeAheadLogging = false

    override val databaseName: String? get() = configuration.name

    override fun setWriteAheadLoggingEnabled(enabled: Boolean) {
        synchronized(lock) {
            writeAheadLogging = enabled
            delegate?.setWriteAheadLoggingEnabled(enabled)
        }
    }

    override val writableDatabase: SupportSQLiteDatabase get() = helper().writableDatabase

    override val readableDatabase: SupportSQLiteDatabase get() = helper().readableDatabase

    override fun close() {
        synchronized(lock) {
            delegate?.close()
            delegate = null
            keyLiteral?.wipe()
            keyLiteral = null
        }
    }

    private fun helper(): SupportSQLiteOpenHelper = delegate ?: synchronized(lock) {
        delegate ?: open().also { delegate = it }
    }

    private fun open(): SupportSQLiteOpenHelper {
        SqlCipherLibrary.ensureLoaded()
        val key = try {
            keyProvider.loadKey()
        } catch (e: DatabaseKeyUnavailableException) {
            throw e
        } catch (e: RuntimeException) {
            throw DatabaseKeyUnavailableException("database key provider failed", e)
        }
        // SQLCipher keeps the literal to key every pooled connection; it is wiped again in close().
        val literal = key.useAndWipe(SqlCipherKeys::rawKeyLiteral)
        keyLiteral = literal
        val helper = SupportOpenHelperFactory(literal, null, writeAheadLogging).create(configuration)
        helper.setWriteAheadLoggingEnabled(writeAheadLogging)
        return helper
    }
}

/** Loads `libsqlcipher.so` exactly once per process. */
object SqlCipherLibrary {
    @Volatile
    private var loaded = false

    fun ensureLoaded() {
        if (loaded) return
        synchronized(this) {
            if (!loaded) {
                System.loadLibrary("sqlcipher")
                loaded = true
            }
        }
    }
}
