package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.PrimaryKey

/**
 * Portable FTS4 full-text index over [MessageEntity.body], available on every SQLite build (framework SQLite,
 * Robolectric, SQLCipher). It is an external-content table: it stores only the inverted index, reading the
 * text from `messages`; Room generates the content-sync triggers. Its `docid` is the message `local_id`.
 *
 * On SQLCipher (which ships FTS5) the primary search index is the FTS5 table `messages_fts5` created by
 * [com.aether.core.database.search.MessageFts5Schema]; this table remains the fallback engine.
 */
@Fts4(
    contentEntity = MessageEntity::class,
    tokenizer = FtsOptions.TOKENIZER_UNICODE61,
    tokenizerArgs = ["remove_diacritics=1"],
    prefix = [2, 3],
)
@Entity(tableName = "messages_fts")
data class MessageFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Long,
    @ColumnInfo(name = "body") val body: String?,
)
