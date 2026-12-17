package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.Instant

/** Key/value bookkeeping about the database file itself (creation time, search index engine, rebuild marks). */
@Entity(tableName = "db_meta")
data class DbMetaEntity(
    @PrimaryKey @ColumnInfo(name = "key") val key: String,
    @ColumnInfo(name = "value") val value: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
) {
    companion object {
        const val KEY_CREATED_AT = "created_at"
        const val KEY_SEARCH_ENGINE = "search_engine"
    }
}
