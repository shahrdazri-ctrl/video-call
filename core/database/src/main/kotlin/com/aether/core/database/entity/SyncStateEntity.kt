package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.aether.core.database.model.ImmutableBytes
import java.time.Instant

/**
 * Resume point of one sync stream (Phase 069): the device mailbox, each channel's delta poll, contacts, the
 * linked-device list, multi-device `SelfSync`, history transfer, etc. Keyed by a stable [scope] string such as
 * `mailbox`, `channel:<id>`, `self_sync`.
 */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey @ColumnInfo(name = "scope") val scope: String,
    @ColumnInfo(name = "cursor") val cursor: String? = null,
    /** Opaque binary cursor (protobuf `SyncCursor`) when the server issues one. */
    @ColumnInfo(name = "cursor_bytes") val cursorBytes: ImmutableBytes? = null,
    @ColumnInfo(name = "last_hlc") val lastHlc: Long = 0,
    @ColumnInfo(name = "last_synced_at") val lastSyncedAt: Instant? = null,
    @ColumnInfo(name = "consecutive_failures") val consecutiveFailures: Int = 0,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
) {
    companion object {
        const val SCOPE_MAILBOX = "mailbox"
        const val SCOPE_SELF_SYNC = "self_sync"
        const val SCOPE_CONTACTS = "contacts"
        const val SCOPE_DEVICE_LIST = "device_list"
        const val SCOPE_STORIES = "stories"

        fun channelScope(channelId: String): String = "channel:$channelId"
    }
}
