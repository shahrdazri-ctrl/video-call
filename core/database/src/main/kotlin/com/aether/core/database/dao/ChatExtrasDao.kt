package com.aether.core.database.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.ChatFolderEntity
import com.aether.core.database.entity.ChatFolderMemberEntity
import com.aether.core.database.entity.DraftEntity
import com.aether.core.database.entity.MessageReminderEntity
import com.aether.core.database.entity.PinTombstoneEntity
import com.aether.core.database.entity.PinnedMessageEntity
import com.aether.core.database.entity.StarredMessageEntity
import com.aether.core.database.relation.MessageWithRelations
import com.aether.core.database.relation.PinnedMessageWithMessage
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/** Pinned messages banner (Phase 109): at most [PinnedMessageEntity.MAX_PER_CHAT] per chat, oldest evicted. */
@Dao
abstract class PinDao {
    @Transaction
    @Query("SELECT * FROM pinned_messages WHERE chat_id = :chatId ORDER BY pinned_at DESC, message_id DESC")
    abstract fun observePinned(chatId: Ulid): Flow<List<PinnedMessageWithMessage>>

    @Upsert
    protected abstract suspend fun upsert(pin: PinnedMessageEntity)

    @Query("SELECT * FROM pinned_messages WHERE chat_id = :chatId AND message_id = :messageId")
    protected abstract suspend fun get(chatId: Ulid, messageId: Ulid): PinnedMessageEntity?

    @Query(
        """
        SELECT message_id FROM pinned_messages WHERE chat_id = :chatId
        ORDER BY pinned_at DESC, message_id DESC LIMIT -1 OFFSET :keep
        """,
    )
    protected abstract suspend fun overflow(chatId: Ulid, keep: Int): List<Ulid>

    @Query("DELETE FROM pinned_messages WHERE chat_id = :chatId AND message_id IN (:messageIds)")
    protected abstract suspend fun deletePins(chatId: Ulid, messageIds: List<Ulid>)

    /** Pins a message (LWW by HLC) and returns the ids evicted to keep at most five pins. */
    @Transaction
    open suspend fun pin(pin: PinnedMessageEntity): List<Ulid> {
        val existing = get(pin.chatId, pin.messageId)
        if (existing != null && existing.hlc >= pin.hlc) return emptyList()
        val tombstone = tombstoneOf(pin.chatId, pin.messageId)
        if (tombstone != null && tombstone.hlc >= pin.hlc) return emptyList()
        upsert(pin)
        val evicted = overflow(pin.chatId, PinnedMessageEntity.MAX_PER_CHAT)
        if (evicted.isNotEmpty()) deletePins(pin.chatId, evicted)
        return evicted
    }

    @Query("DELETE FROM pinned_messages WHERE chat_id = :chatId AND message_id = :messageId AND hlc <= :hlc")
    protected abstract suspend fun deletePin(chatId: Ulid, messageId: Ulid, hlc: Long): Int

    @Query("SELECT EXISTS(SELECT 1 FROM pinned_messages WHERE chat_id = :chatId AND message_id = :messageId)")
    abstract suspend fun isPinned(chatId: Ulid, messageId: Ulid): Boolean

    @Query("SELECT * FROM pin_tombstones WHERE chat_id = :chatId AND message_id = :messageId")
    abstract suspend fun tombstoneOf(chatId: Ulid, messageId: Ulid): PinTombstoneEntity?

    @Upsert
    protected abstract suspend fun upsertTombstone(tombstone: PinTombstoneEntity)

    /** Unpins as of [hlc] (LWW): a newer pin survives; otherwise the pin is removed and a tombstone recorded. */
    @Transaction
    open suspend fun unpin(chatId: Ulid, messageId: Ulid, hlc: Long): Int {
        val existing = get(chatId, messageId)
        if (existing != null && existing.hlc > hlc) return 0
        val deleted = deletePin(chatId, messageId, hlc)
        val current = tombstoneOf(chatId, messageId)
        if (current == null || current.hlc < hlc) upsertTombstone(PinTombstoneEntity(chatId, messageId, hlc))
        return deleted
    }
}

/** Starred messages and "remind me" triggers (Phase 097). */
@Dao
interface StarDao {
    @Upsert
    suspend fun star(star: StarredMessageEntity)

    @Query("DELETE FROM starred_messages WHERE message_id = :messageId")
    suspend fun unstar(messageId: Ulid): Int

    @Query("SELECT * FROM starred_messages WHERE message_id = :messageId")
    suspend fun getStar(messageId: Ulid): StarredMessageEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM starred_messages WHERE message_id = :messageId)")
    fun observeIsStarred(messageId: Ulid): Flow<Boolean>

    /** Global "Starred Messages" screen, most recently starred first. */
    @Transaction
    @Query("SELECT m.* FROM messages m JOIN starred_messages s ON s.message_id = m.id ORDER BY s.starred_at DESC")
    fun starredPagingSource(): PagingSource<Int, MessageWithRelations>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun addReminder(reminder: MessageReminderEntity)

    @Query("SELECT * FROM message_reminders WHERE fired_at IS NULL ORDER BY remind_at ASC")
    fun observePendingReminders(): Flow<List<MessageReminderEntity>>

    @Query("SELECT * FROM message_reminders WHERE fired_at IS NULL AND remind_at <= :now ORDER BY remind_at ASC")
    suspend fun dueReminders(now: Instant): List<MessageReminderEntity>

    @Query("UPDATE message_reminders SET fired_at = :at WHERE id = :id AND fired_at IS NULL")
    suspend fun markReminderFired(id: Ulid, at: Instant): Int

    @Query("DELETE FROM message_reminders WHERE id = :id")
    suspend fun deleteReminder(id: Ulid): Int
}

@Dao
interface DraftDao {
    @Query("SELECT * FROM drafts WHERE chat_id = :chatId")
    fun observe(chatId: Ulid): Flow<DraftEntity?>

    @Query("SELECT * FROM drafts WHERE chat_id = :chatId")
    suspend fun get(chatId: Ulid): DraftEntity?

    @Upsert
    suspend fun upsert(draft: DraftEntity)

    @Query("DELETE FROM drafts WHERE chat_id = :chatId")
    suspend fun delete(chatId: Ulid): Int

    /** Applies a draft from another linked device only if it is newer (LWW by HLC); blank text clears it. */
    @Transaction
    suspend fun mergeRemote(draft: DraftEntity): Boolean {
        val current = get(draft.chatId)
        if (current != null && current.hlc >= draft.hlc) return false
        if (draft.text.isBlank()) delete(draft.chatId) else upsert(draft)
        return true
    }
}

@Dao
abstract class FolderDao {
    @Query("SELECT * FROM chat_folders ORDER BY position ASC")
    abstract fun observeFolders(): Flow<List<ChatFolderEntity>>

    @Upsert
    abstract suspend fun upsert(folder: ChatFolderEntity)

    @Query("SELECT * FROM chat_folders WHERE id = :id")
    abstract suspend fun get(id: Ulid): ChatFolderEntity?

    @Query("SELECT COALESCE(MAX(position), -1) FROM chat_folders")
    abstract suspend fun maxPosition(): Int

    /** System tabs are permanent. */
    @Query("DELETE FROM chat_folders WHERE id = :id AND is_system = 0")
    abstract suspend fun delete(id: Ulid): Int

    @Upsert
    abstract suspend fun setMembership(member: ChatFolderMemberEntity)

    @Query("DELETE FROM chat_folder_members WHERE folder_id = :folderId AND chat_id = :chatId")
    abstract suspend fun clearMembership(folderId: Ulid, chatId: Ulid): Int

    @Query("SELECT folder_id FROM chat_folder_members WHERE chat_id = :chatId AND is_excluded = 0")
    abstract fun observeExplicitFoldersOf(chatId: Ulid): Flow<List<Ulid>>

    @Query("UPDATE chat_folders SET position = :position, updated_at = :at WHERE id = :id")
    protected abstract suspend fun setPosition(id: Ulid, position: Int, at: Instant)

    /** Persists a drag-to-reorder of the folder tabs. */
    @Transaction
    open suspend fun reorder(orderedIds: List<Ulid>, at: Instant) {
        orderedIds.forEachIndexed { index, id -> setPosition(id, index, at) }
    }
}
