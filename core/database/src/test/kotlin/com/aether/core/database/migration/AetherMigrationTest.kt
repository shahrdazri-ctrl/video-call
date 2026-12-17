package com.aether.core.database.migration

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.aether.core.database.AetherDatabase
import com.aether.core.database.AetherMigrations
import com.aether.core.database.TestDatabases
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Migration scaffold (Phase 018). Version 1 is the baseline: the database built from the exported schema JSON must
 * be accepted by the compiled Room schema (identity hash match). Every migration later registered in
 * [AetherMigrations.ALL] is replayed from its start version and validated against the exported target schema.
 */
@RunWith(RobolectricTestRunner::class)
class AetherMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AetherDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun baselineSchemaFromJsonOpensWithCompiledRoomSchema() {
        helper.createDatabase(DB_NAME, 1).use { db ->
            db.execSQL(
                "INSERT INTO chats (id, type, unread_count, unread_mention_count, is_marked_unread, is_archived, is_locked, " +
                    "mute_mentions_override, is_screen_secure, created_at, updated_at, hlc) " +
                    "VALUES ('01J0000000000000000000CHAT', 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)",
            )
        }
        val room = Room.databaseBuilder(TestDatabases.context, AetherDatabase::class.java, DB_NAME)
            .openHelperFactory(FrameworkSQLiteOpenHelperFactory())
            .apply { AetherMigrations.ALL.forEach { addMigrations(it) } }
            .allowMainThreadQueries()
            .build()
        try {
            val chats = runBlocking { room.chatDao().observeChatList(archived = false, includeLocked = false).first() }
            assertEquals(1, chats.size)
        } finally {
            room.close()
        }
    }

    @Test
    fun everyRegisteredMigrationProducesTheExportedSchema() {
        AetherMigrations.ALL.forEach { migration ->
            val name = "migration-${migration.startVersion}-${migration.endVersion}.db"
            helper.createDatabase(name, migration.startVersion).close()
            helper.runMigrationsAndValidate(name, migration.endVersion, true, migration).close()
        }
        val versions = AetherMigrations.ALL.map { it.endVersion }
        assertTrue("migrations must end at the current version", versions.isEmpty() || versions.max() == AetherDatabase.VERSION)
    }

    private companion object {
        const val DB_NAME = "migration-baseline.db"
    }
}
