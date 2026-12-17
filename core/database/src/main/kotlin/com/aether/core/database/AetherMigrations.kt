package com.aether.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Registry of hand-written schema migrations. Version 1 is the baseline schema; every entry is exercised by
 * `AetherMigrationTest` against the exported schema JSON of its end version.
 */
object AetherMigrations {
    /**
     * 1 → 2: LWW tombstones for reactions (Phase 094, gap G6) and pins (Phase 109, gap G5), so removals synced over
     * the wire win over older adds that arrive late.
     */
    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `reaction_tombstones` (`message_id` TEXT NOT NULL, `reactor_user_id` TEXT NOT NULL, " +
                    "`hlc` INTEGER NOT NULL, PRIMARY KEY(`message_id`, `reactor_user_id`), " +
                    "FOREIGN KEY(`message_id`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `pin_tombstones` (`chat_id` TEXT NOT NULL, `message_id` TEXT NOT NULL, " +
                    "`hlc` INTEGER NOT NULL, PRIMARY KEY(`chat_id`, `message_id`), " +
                    "FOREIGN KEY(`chat_id`) REFERENCES `chats`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                    "FOREIGN KEY(`message_id`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_pin_tombstones_message_id` ON `pin_tombstones` (`message_id`)")
        }
    }

    val ALL: List<Migration> = listOf(MIGRATION_1_2)
}
