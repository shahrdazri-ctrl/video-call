package com.aether.core.database

import androidx.room.migration.Migration

/**
 * Registry of hand-written schema migrations. Version 1 is the baseline schema, so the list is empty until
 * the first released schema change; every future entry must be exercised by `AetherMigrationTest`.
 */
object AetherMigrations {
    val ALL: List<Migration> = emptyList()
}
