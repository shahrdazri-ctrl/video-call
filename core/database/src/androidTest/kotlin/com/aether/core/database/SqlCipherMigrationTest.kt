package com.aether.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aether.core.common.useAndWipe
import com.aether.core.database.security.SqlCipherKeys
import com.aether.core.database.security.SqlCipherLibrary
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Migration scaffold on the encrypted store: databases are created from the exported schema JSON *through
 * SQLCipher* and must open with the production [com.aether.core.database.security.SqlCipherOpenHelperFactory];
 * each registered migration is replayed and validated on an encrypted file.
 */
@RunWith(AndroidJUnit4::class)
class SqlCipherMigrationTest {
    private val key = SqlCipherTestDatabases.testKey(seed = 11)

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AetherDatabase::class.java,
        emptyList(),
        SqlCipherLibrary.ensureLoaded().let { SupportOpenHelperFactory(key.copyOf().useAndWipe(SqlCipherKeys::rawKeyLiteral)) },
    )

    @Test
    fun encryptedBaselineOpensWithProductionFactory() {
        helper.createDatabase(NAME, 1).use { db ->
            db.execSQL(
                "INSERT INTO users (id, display_name, identity_verified, is_contact, is_blocked, is_self, is_close_friend, " +
                    "created_at, updated_at) VALUES ('me', 'Me', 0, 0, 0, 1, 0, 0, 0)",
            )
        }
        val room = SqlCipherTestDatabases.open(NAME, key, deleteFirst = false)
        try {
            assertEquals("Me", runBlocking { room.userDao().get("me") }?.displayName)
        } finally {
            room.close()
            SqlCipherTestDatabases.context.deleteDatabase(NAME)
        }
    }

    @Test
    fun registeredMigrationsValidateOnEncryptedFiles() {
        AetherMigrations.ALL.forEach { migration ->
            val name = "enc-migration-${migration.startVersion}.db"
            helper.createDatabase(name, migration.startVersion).close()
            helper.runMigrationsAndValidate(name, migration.endVersion, true, migration).close()
        }
    }

    private companion object {
        const val NAME = "enc-migration-baseline.db"
    }
}
