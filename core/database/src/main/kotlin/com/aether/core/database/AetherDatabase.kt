package com.aether.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.aether.core.database.converter.CoreConverters
import com.aether.core.database.converter.EnumConverters
import com.aether.core.database.dao.DbMetaDao
import com.aether.core.database.dao.MessageSearchDao
import com.aether.core.database.entity.AttachmentChunkEntity
import com.aether.core.database.entity.AttachmentEntity
import com.aether.core.database.entity.BandwidthUsageEntity
import com.aether.core.database.entity.CallLogEntity
import com.aether.core.database.entity.ChannelEntity
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.ChatFolderEntity
import com.aether.core.database.entity.ChatFolderMemberEntity
import com.aether.core.database.entity.ChecklistItemEntity
import com.aether.core.database.entity.CommunityEntity
import com.aether.core.database.entity.ContactCardEntity
import com.aether.core.database.entity.DbMetaEntity
import com.aether.core.database.entity.DeviceEntity
import com.aether.core.database.entity.DraftEntity
import com.aether.core.database.entity.GroupEntity
import com.aether.core.database.entity.GroupMemberEntity
import com.aether.core.database.entity.LinkPreviewEntity
import com.aether.core.database.entity.MentionEntity
import com.aether.core.database.entity.MessageEditEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.entity.MessageFtsEntity
import com.aether.core.database.entity.MessageLocationEntity
import com.aether.core.database.entity.MessageReminderEntity
import com.aether.core.database.entity.OutboxEntity
import com.aether.core.database.entity.PinnedMessageEntity
import com.aether.core.database.entity.PollEntity
import com.aether.core.database.entity.PollOptionEntity
import com.aether.core.database.entity.PollVoteEntity
import com.aether.core.database.entity.ReactionEntity
import com.aether.core.database.entity.ReadReceiptEntity
import com.aether.core.database.entity.StarredMessageEntity
import com.aether.core.database.entity.StoryAudienceMemberEntity
import com.aether.core.database.entity.StoryEntity
import com.aether.core.database.entity.StoryViewEntity
import com.aether.core.database.entity.SyncStateEntity
import com.aether.core.database.entity.UserEntity

/**
 * The single encrypted local source of truth (law 2). Schema JSON is exported to `core/database/schemas`
 * and every version bump must ship a [androidx.room.migration.Migration] covered by `MigrationTestHelper`.
 */
@Database(
    entities = [
        DbMetaEntity::class,
        UserEntity::class,
        DeviceEntity::class,
        ChatEntity::class,
        MessageEntity::class,
        ReactionEntity::class,
        AttachmentEntity::class,
        OutboxEntity::class,
        ReadReceiptEntity::class,
        GroupEntity::class,
        GroupMemberEntity::class,
        CommunityEntity::class,
        ChannelEntity::class,
        CallLogEntity::class,
        StoryEntity::class,
        StoryViewEntity::class,
        StoryAudienceMemberEntity::class,
        PollEntity::class,
        PollOptionEntity::class,
        PollVoteEntity::class,
        ChecklistItemEntity::class,
        SyncStateEntity::class,
        MessageEditEntity::class,
        PinnedMessageEntity::class,
        StarredMessageEntity::class,
        MessageReminderEntity::class,
        MentionEntity::class,
        LinkPreviewEntity::class,
        MessageLocationEntity::class,
        ContactCardEntity::class,
        DraftEntity::class,
        ChatFolderEntity::class,
        ChatFolderMemberEntity::class,
        AttachmentChunkEntity::class,
        BandwidthUsageEntity::class,
        MessageFtsEntity::class,
    ],
    version = AetherDatabase.VERSION,
    exportSchema = true,
)
@TypeConverters(CoreConverters::class, EnumConverters::class)
abstract class AetherDatabase : RoomDatabase() {
    abstract fun dbMetaDao(): DbMetaDao

    abstract fun messageSearchDao(): MessageSearchDao

    companion object {
        const val VERSION = 1
    }
}
