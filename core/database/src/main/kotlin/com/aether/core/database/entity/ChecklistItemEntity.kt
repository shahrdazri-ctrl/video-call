package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aether.core.common.id.Ulid
import java.time.Instant

/**
 * One element of a collaborative CRDT checklist (Phase 108) living in a
 * [com.aether.core.database.model.MessageType.CHECKLIST] message.
 *
 * Each mutable field is an independent last-writer-wins register stamped with its own packed HLC
 * (`*_hlc`, ties broken by the writer's ULID in the sync layer), so concurrent offline edits of different
 * fields of the same item merge without loss. Deletion is a tombstone ([isDeleted]) so a late concurrent
 * edit can never resurrect a removed item. [position] is a fractional index string: inserting between two
 * items never rewrites siblings.
 */
@Entity(
    tableName = "checklist_items",
    foreignKeys = [
        ForeignKey(entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["message_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["message_id", "position"])],
)
data class ChecklistItemEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Ulid,
    @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "text") val text: String,
    @ColumnInfo(name = "text_hlc") val textHlc: Long,
    @ColumnInfo(name = "is_checked") val isChecked: Boolean = false,
    @ColumnInfo(name = "checked_by") val checkedBy: String? = null,
    @ColumnInfo(name = "checked_hlc") val checkedHlc: Long = 0,
    @ColumnInfo(name = "position") val position: String,
    @ColumnInfo(name = "position_hlc") val positionHlc: Long = 0,
    @ColumnInfo(name = "is_deleted") val isDeleted: Boolean = false,
    @ColumnInfo(name = "deleted_hlc") val deletedHlc: Long = 0,
    @ColumnInfo(name = "created_by") val createdBy: String,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
) {
    /** Field-wise LWW merge with a remote replica of the same item (commutative, associative, idempotent). */
    fun merge(remote: ChecklistItemEntity): ChecklistItemEntity {
        require(remote.id == id) { "cannot merge different checklist items" }
        var merged = this
        if (remote.textHlc > textHlc) merged = merged.copy(text = remote.text, textHlc = remote.textHlc)
        if (remote.checkedHlc > checkedHlc) {
            merged = merged.copy(isChecked = remote.isChecked, checkedBy = remote.checkedBy, checkedHlc = remote.checkedHlc)
        }
        if (remote.positionHlc > positionHlc) merged = merged.copy(position = remote.position, positionHlc = remote.positionHlc)
        if (remote.deletedHlc > deletedHlc) merged = merged.copy(isDeleted = remote.isDeleted, deletedHlc = remote.deletedHlc)
        // Tombstones are sticky: once any replica deleted the item it stays deleted.
        if (isDeleted || remote.isDeleted) merged = merged.copy(isDeleted = true, deletedHlc = maxOf(deletedHlc, remote.deletedHlc))
        return merged
    }
}
