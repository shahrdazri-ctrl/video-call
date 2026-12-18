package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aether.core.common.id.Ulid
import com.aether.core.database.model.AudienceListType
import com.aether.core.database.model.ImmutableBytes
import com.aether.core.database.model.StoryAudience
import com.aether.core.database.model.StoryMediaType
import com.aether.core.database.model.TransferState
import java.time.Instant

/** A 24-hour ephemeral Story frame (Phase 161), own or received. */
@Entity(
    tableName = "stories",
    indices = [
        Index(value = ["author_user_id", "created_at"]),
        Index(value = ["expires_at"]),
    ],
)
data class StoryEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Ulid,
    @ColumnInfo(name = "author_user_id") val authorUserId: String,
    @ColumnInfo(name = "is_outgoing") val isOutgoing: Boolean,
    @ColumnInfo(name = "media_type") val mediaType: StoryMediaType,
    /** Text-card content or media caption. */
    @ColumnInfo(name = "body") val body: String? = null,
    /** Serialized text-card styling (font, gradient/mesh background) owned by the Story studio. */
    @ColumnInfo(name = "style_spec") val styleSpec: String? = null,
    @ColumnInfo(name = "mime_type") val mimeType: String? = null,
    @ColumnInfo(name = "width") val width: Int? = null,
    @ColumnInfo(name = "height") val height: Int? = null,
    @ColumnInfo(name = "duration_ms") val durationMs: Long? = null,
    @ColumnInfo(name = "thumb_hash") val thumbHash: ImmutableBytes? = null,
    @ColumnInfo(name = "remote_id") val remoteId: String? = null,
    @ColumnInfo(name = "media_key") val mediaKey: ImmutableBytes? = null,
    @ColumnInfo(name = "local_path") val localPath: String? = null,
    @ColumnInfo(name = "transfer_state") val transferState: TransferState = TransferState.REMOTE,
    @ColumnInfo(name = "audience") val audience: StoryAudience,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "expires_at") val expiresAt: Instant,
    @ColumnInfo(name = "seen_at") val seenAt: Instant? = null,
    @ColumnInfo(name = "view_count") val viewCount: Int = 0,
    /** Plaintext size of the main media object (needed to decrypt its chunks; schema v3). */
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long? = null,
    /** SHA-256 of the main media plaintext, checked after download (schema v3). */
    @ColumnInfo(name = "sha256") val sha256: ImmutableBytes? = null,
    /** ~8 KB micro-preview fetched first on 2G/3G (Phase 162 progressive prefetch; schema v3). */
    @ColumnInfo(name = "preview_remote_id") val previewRemoteId: String? = null,
    @ColumnInfo(name = "preview_media_key") val previewMediaKey: ImmutableBytes? = null,
    @ColumnInfo(name = "preview_size_bytes") val previewSizeBytes: Long? = null,
    @ColumnInfo(name = "preview_local_path") val previewLocalPath: String? = null,
)

/** Who viewed one of our stories, and their optional reaction. */
@Entity(
    tableName = "story_views",
    primaryKeys = ["story_id", "viewer_user_id"],
    foreignKeys = [
        ForeignKey(entity = StoryEntity::class, parentColumns = ["id"], childColumns = ["story_id"], onDelete = ForeignKey.CASCADE),
    ],
)
data class StoryViewEntity(
    @ColumnInfo(name = "story_id") val storyId: Ulid,
    @ColumnInfo(name = "viewer_user_id") val viewerUserId: String,
    @ColumnInfo(name = "viewed_at") val viewedAt: Instant,
    @ColumnInfo(name = "reaction_emoji") val reactionEmoji: String? = null,
)

/** Membership of the reusable story audience lists (Close Friends, "Contacts except…", "Only share with…"). */
@Entity(
    tableName = "story_audience_members",
    primaryKeys = ["list_type", "user_id"],
    indices = [Index(value = ["user_id"])],
)
data class StoryAudienceMemberEntity(
    @ColumnInfo(name = "list_type") val listType: AudienceListType,
    @ColumnInfo(name = "user_id") val userId: String,
    @ColumnInfo(name = "added_at") val addedAt: Instant,
)
