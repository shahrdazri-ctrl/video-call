package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aether.core.common.id.Ulid
import java.time.Instant

/** Unsent composer draft per chat (Phase 093), synced across linked devices (Phase 166). */
@Entity(
    tableName = "drafts",
    foreignKeys = [
        ForeignKey(entity = ChatEntity::class, parentColumns = ["id"], childColumns = ["chat_id"], onDelete = ForeignKey.CASCADE),
    ],
)
data class DraftEntity(
    @PrimaryKey @ColumnInfo(name = "chat_id") val chatId: Ulid,
    @ColumnInfo(name = "text") val text: String,
    @ColumnInfo(name = "reply_to_message_id") val replyToMessageId: Ulid? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
    @ColumnInfo(name = "hlc") val hlc: Long = 0,
)

/**
 * Smart folder / custom chat tab (Phase 086). Chats match when they satisfy [includeRules] (any rule) and no
 * [excludeRules], plus explicit per-chat overrides in `chat_folder_members`.
 */
@Entity(tableName = "chat_folders", indices = [Index(value = ["position"])])
data class ChatFolderEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Ulid,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "emoji") val emoji: String? = null,
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "include_rules") val includeRules: Int = 0,
    @ColumnInfo(name = "exclude_rules") val excludeRules: Int = 0,
    /** Built-in tabs (All, Unread, Personal, Groups, Channels, Vault) cannot be deleted. */
    @ColumnInfo(name = "is_system") val isSystem: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
    @ColumnInfo(name = "hlc") val hlc: Long = 0,
)

/** Rule bits for [ChatFolderEntity.includeRules] / [ChatFolderEntity.excludeRules]. */
object FolderRules {
    const val CONTACTS = 1 shl 0
    const val NON_CONTACTS = 1 shl 1
    const val GROUPS = 1 shl 2
    const val CHANNELS = 1 shl 3
    const val MUTED = 1 shl 4
    const val UNREAD = 1 shl 5
    const val ARCHIVED = 1 shl 6
}

/** Explicit chat ⇄ folder assignment; [isExcluded] pins a chat out of a rule-matched folder. */
@Entity(
    tableName = "chat_folder_members",
    primaryKeys = ["folder_id", "chat_id"],
    foreignKeys = [
        ForeignKey(entity = ChatFolderEntity::class, parentColumns = ["id"], childColumns = ["folder_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = ChatEntity::class, parentColumns = ["id"], childColumns = ["chat_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["chat_id"])],
)
data class ChatFolderMemberEntity(
    @ColumnInfo(name = "folder_id") val folderId: Ulid,
    @ColumnInfo(name = "chat_id") val chatId: Ulid,
    @ColumnInfo(name = "is_excluded") val isExcluded: Boolean = false,
)
