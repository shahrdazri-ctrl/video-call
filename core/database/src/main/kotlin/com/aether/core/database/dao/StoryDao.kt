package com.aether.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.StoryAudienceMemberEntity
import com.aether.core.database.entity.StoryEntity
import com.aether.core.database.entity.StoryViewEntity
import com.aether.core.database.model.AudienceListType
import com.aether.core.database.model.TransferState
import com.aether.core.database.relation.StoryAuthorSummary
import com.aether.core.database.relation.StoryWithViews
import java.time.Instant
import kotlinx.coroutines.flow.Flow

@Dao
abstract class StoryDao {
    @Upsert
    abstract suspend fun upsert(story: StoryEntity)

    @Query("SELECT * FROM stories WHERE id = :id")
    abstract suspend fun get(id: Ulid): StoryEntity?

    /** Story halo strip: one row per author with unexpired stories; own ring first, then authors with unseen stories. */
    @Query(
        """
        SELECT author_user_id, MAX(created_at) AS latest_at, COUNT(*) AS story_count,
               SUM(CASE WHEN seen_at IS NULL AND is_outgoing = 0 THEN 1 ELSE 0 END) AS unseen_count
        FROM stories WHERE expires_at > :now
        GROUP BY author_user_id
        ORDER BY MAX(is_outgoing) DESC, (unseen_count = 0), latest_at DESC, author_user_id ASC
        """,
    )
    abstract fun observeAuthors(now: Instant): Flow<List<StoryAuthorSummary>>

    /** One author's active stories in playback order. */
    @Transaction
    @Query("SELECT * FROM stories WHERE author_user_id = :authorUserId AND expires_at > :now ORDER BY created_at ASC")
    abstract fun observeByAuthor(authorUserId: String, now: Instant): Flow<List<StoryWithViews>>

    /** Low-bandwidth prefetch queue: unseen received stories whose media is still remote (`transfer_state` 4 = REMOTE). */
    @Query(
        """
        SELECT * FROM stories WHERE expires_at > :now AND seen_at IS NULL AND is_outgoing = 0
          AND transfer_state = 4
        ORDER BY created_at ASC LIMIT :limit
        """,
    )
    abstract suspend fun prefetchCandidates(now: Instant, limit: Int): List<StoryEntity>

    @Query("UPDATE stories SET seen_at = :at WHERE id = :id AND seen_at IS NULL")
    abstract suspend fun markSeen(id: Ulid, at: Instant): Int

    @Query("UPDATE stories SET local_path = :localPath, transfer_state = :state WHERE id = :id")
    abstract suspend fun setMedia(id: Ulid, localPath: String?, state: TransferState): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertView(view: StoryViewEntity): Long

    @Query("UPDATE story_views SET reaction_emoji = :emoji WHERE story_id = :storyId AND viewer_user_id = :viewer")
    protected abstract suspend fun setViewReaction(storyId: Ulid, viewer: String, emoji: String?)

    @Query("UPDATE stories SET view_count = (SELECT COUNT(*) FROM story_views WHERE story_id = :storyId) WHERE id = :storyId")
    protected abstract suspend fun refreshViewCount(storyId: Ulid)

    /** Records a viewer of our story (first view wins; a later reaction updates it). */
    @Transaction
    open suspend fun recordView(view: StoryViewEntity) {
        if (insertView(view) == -1L && view.reactionEmoji != null) setViewReaction(view.storyId, view.viewerUserId, view.reactionEmoji)
        refreshViewCount(view.storyId)
    }

    @Query("SELECT local_path FROM stories WHERE expires_at <= :now AND local_path IS NOT NULL")
    protected abstract suspend fun expiredPaths(now: Instant): List<String>

    @Query("DELETE FROM stories WHERE expires_at <= :now")
    protected abstract suspend fun deleteExpired(now: Instant): Int

    /** 24-hour expiry sweep; returns media files to delete. */
    @Transaction
    open suspend fun purgeExpired(now: Instant): List<String> {
        val paths = expiredPaths(now)
        deleteExpired(now)
        return paths
    }

    @Query("SELECT user_id FROM story_audience_members WHERE list_type = :type ORDER BY added_at")
    abstract fun observeAudience(type: AudienceListType): Flow<List<String>>

    @Query("SELECT user_id FROM story_audience_members WHERE list_type = :type")
    abstract suspend fun audience(type: AudienceListType): List<String>

    @Query("DELETE FROM story_audience_members WHERE list_type = :type")
    protected abstract suspend fun clearAudience(type: AudienceListType)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertAudience(members: List<StoryAudienceMemberEntity>)

    /** Replaces a whole audience list (Close Friends editor). */
    @Transaction
    open suspend fun setAudience(type: AudienceListType, userIds: Collection<String>, at: Instant) {
        clearAudience(type)
        insertAudience(userIds.distinct().map { StoryAudienceMemberEntity(type, it, at) })
    }
}
