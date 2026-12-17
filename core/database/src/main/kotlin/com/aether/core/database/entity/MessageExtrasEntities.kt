package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aether.core.common.id.Ulid
import com.aether.core.database.model.ImmutableBytes
import java.time.Instant

/** Local audit history of edits (Phase 101): one row per superseded version of a message body. */
@Entity(
    tableName = "message_edits",
    primaryKeys = ["message_id", "version"],
    foreignKeys = [
        ForeignKey(entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["message_id"], onDelete = ForeignKey.CASCADE),
    ],
)
data class MessageEditEntity(
    @ColumnInfo(name = "message_id") val messageId: Ulid,
    /** The edit version that this body was replaced by (1 = first edit). */
    @ColumnInfo(name = "version") val version: Int,
    @ColumnInfo(name = "previous_body") val previousBody: String?,
    @ColumnInfo(name = "edited_at") val editedAt: Instant,
    @ColumnInfo(name = "hlc") val hlc: Long = 0,
)

/** Pinned message banner entry (Phase 109); at most [MAX_PER_CHAT] per chat, enforced by `PinDao`. */
@Entity(
    tableName = "pinned_messages",
    primaryKeys = ["chat_id", "message_id"],
    foreignKeys = [
        ForeignKey(entity = ChatEntity::class, parentColumns = ["id"], childColumns = ["chat_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["message_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["message_id"]), Index(value = ["chat_id", "pinned_at"])],
)
data class PinnedMessageEntity(
    @ColumnInfo(name = "chat_id") val chatId: Ulid,
    @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "pinned_by") val pinnedBy: String? = null,
    @ColumnInfo(name = "pinned_at") val pinnedAt: Instant,
    @ColumnInfo(name = "hlc") val hlc: Long = 0,
) {
    companion object {
        const val MAX_PER_CHAT = 5
    }
}

/** Starred / bookmarked message (Phase 097), synced across linked devices. */
@Entity(
    tableName = "starred_messages",
    foreignKeys = [
        ForeignKey(entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["message_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["starred_at"])],
)
data class StarredMessageEntity(
    @PrimaryKey @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "starred_at") val starredAt: Instant,
    @ColumnInfo(name = "hlc") val hlc: Long = 0,
)

/** "Remind me about this message" trigger (Phase 097). */
@Entity(
    tableName = "message_reminders",
    foreignKeys = [
        ForeignKey(entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["message_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["message_id"]), Index(value = ["fired_at", "remind_at"])],
)
data class MessageReminderEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Ulid,
    @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "remind_at") val remindAt: Instant,
    /** Unique WorkManager/AlarmManager work name so the reminder can be cancelled. */
    @ColumnInfo(name = "work_name") val workName: String,
    @ColumnInfo(name = "fired_at") val firedAt: Instant? = null,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
)

/** `@mention` span inside a message body (`@everyone` is [MessageEntity.mentionsEveryone]). */
@Entity(
    tableName = "mentions",
    primaryKeys = ["message_id", "user_id", "start"],
    foreignKeys = [
        ForeignKey(entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["message_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["user_id"])],
)
data class MentionEntity(
    @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "user_id") val userId: String,
    /** UTF-16 offset of the mention in the body. */
    @ColumnInfo(name = "start") val start: Int,
    @ColumnInfo(name = "length") val length: Int,
)

/** Privacy-proxied link preview (Phase 076) for the first URL in a message. */
@Entity(
    tableName = "link_previews",
    foreignKeys = [
        ForeignKey(entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["message_id"], onDelete = ForeignKey.CASCADE),
    ],
)
data class LinkPreviewEntity(
    @PrimaryKey @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "url") val url: String,
    @ColumnInfo(name = "title") val title: String? = null,
    @ColumnInfo(name = "description") val description: String? = null,
    @ColumnInfo(name = "site_name") val siteName: String? = null,
    @ColumnInfo(name = "thumb_hash") val thumbHash: ImmutableBytes? = null,
    @ColumnInfo(name = "image_remote_id") val imageRemoteId: String? = null,
    @ColumnInfo(name = "fetched_at") val fetchedAt: Instant,
)

/** Static pin or live location share (Phase 115). Live shares update in place until [liveUntil]. */
@Entity(
    tableName = "message_locations",
    foreignKeys = [
        ForeignKey(entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["message_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["is_live", "live_until"])],
)
data class MessageLocationEntity(
    @PrimaryKey @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "latitude") val latitude: Double,
    @ColumnInfo(name = "longitude") val longitude: Double,
    @ColumnInfo(name = "accuracy_meters") val accuracyMeters: Float? = null,
    @ColumnInfo(name = "heading_degrees") val headingDegrees: Float? = null,
    @ColumnInfo(name = "label") val label: String? = null,
    @ColumnInfo(name = "address") val address: String? = null,
    @ColumnInfo(name = "map_thumbnail_path") val mapThumbnailPath: String? = null,
    @ColumnInfo(name = "is_live") val isLive: Boolean = false,
    @ColumnInfo(name = "live_until") val liveUntil: Instant? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)

/** Shared contact card (vCard) inside a message (Phase 116); a message may carry several. */
@Entity(
    tableName = "contact_cards",
    primaryKeys = ["message_id", "position"],
    foreignKeys = [
        ForeignKey(entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["message_id"], onDelete = ForeignKey.CASCADE),
    ],
)
data class ContactCardEntity(
    @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "vcard") val vcard: String,
    /** Set when the card resolves to an Aether account ("Message on Aether"). */
    @ColumnInfo(name = "aether_user_id") val aetherUserId: String? = null,
)

/**
 * Removal marker for a user's reaction on a message (Phase 094, gap G6). Reactions are a last-writer-wins register per
 * (message, reactor): a removal must survive as a tombstone so that an older "add" arriving later (multi-device,
 * out-of-order mailbox delivery) does not resurrect the reaction. Only the newest removal per register is kept.
 */
@Entity(
    tableName = "reaction_tombstones",
    primaryKeys = ["message_id", "reactor_user_id"],
    foreignKeys = [
        ForeignKey(entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["message_id"], onDelete = ForeignKey.CASCADE),
    ],
)
data class ReactionTombstoneEntity(
    @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "reactor_user_id") val reactorUserId: String,
    @ColumnInfo(name = "hlc") val hlc: Long,
)

/**
 * Unpin marker (Phase 109, gap G5). Pins travel on the wire as LWW operations stamped with the sender's HLC; an unpin
 * leaves this tombstone so a stale pin replayed later cannot bring the message back into the banner.
 */
@Entity(
    tableName = "pin_tombstones",
    primaryKeys = ["chat_id", "message_id"],
    foreignKeys = [
        ForeignKey(entity = ChatEntity::class, parentColumns = ["id"], childColumns = ["chat_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["message_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["message_id"])],
)
data class PinTombstoneEntity(
    @ColumnInfo(name = "chat_id") val chatId: Ulid,
    @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "hlc") val hlc: Long,
)
