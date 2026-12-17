package com.aether.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.ChecklistItemEntity
import kotlinx.coroutines.flow.Flow

/** CRDT checklist storage: every write goes through [merge], so local and remote operations converge identically. */
@Dao
abstract class ChecklistDao {
    @Upsert
    protected abstract suspend fun upsertAll(items: List<ChecklistItemEntity>)

    @Query("SELECT * FROM checklist_items WHERE id IN (:ids)")
    protected abstract suspend fun getAll(ids: List<Ulid>): List<ChecklistItemEntity>

    @Query("SELECT * FROM checklist_items WHERE id = :id")
    abstract suspend fun get(id: Ulid): ChecklistItemEntity?

    /** Visible items in fractional-index order. */
    @Query("SELECT * FROM checklist_items WHERE message_id = :messageId AND is_deleted = 0 ORDER BY position ASC, id ASC")
    abstract fun observeItems(messageId: Ulid): Flow<List<ChecklistItemEntity>>

    /** Full replica including tombstones (for anti-entropy sync). */
    @Query("SELECT * FROM checklist_items WHERE message_id = :messageId ORDER BY id ASC")
    abstract suspend fun replica(messageId: Ulid): List<ChecklistItemEntity>

    /** Merges item states (local edits or remote operations) field-wise LWW; returns the stored results. */
    @Transaction
    open suspend fun merge(items: List<ChecklistItemEntity>): List<ChecklistItemEntity> {
        if (items.isEmpty()) return emptyList()
        val existing = getAll(items.map { it.id }.distinct()).associateBy { it.id }
        val merged = LinkedHashMap<Ulid, ChecklistItemEntity>()
        items.forEach { incoming ->
            val base = merged[incoming.id] ?: existing[incoming.id]
            merged[incoming.id] = base?.merge(incoming) ?: incoming
        }
        upsertAll(merged.values.toList())
        return merged.values.toList()
    }
}
