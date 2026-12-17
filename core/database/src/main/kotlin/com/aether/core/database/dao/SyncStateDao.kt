package com.aether.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.aether.core.database.entity.SyncStateEntity
import java.time.Instant
import kotlinx.coroutines.flow.Flow

@Dao
abstract class SyncStateDao {
    @Upsert
    abstract suspend fun upsert(state: SyncStateEntity)

    @Query("SELECT * FROM sync_state WHERE scope = :scope")
    abstract suspend fun get(scope: String): SyncStateEntity?

    @Query("SELECT * FROM sync_state WHERE scope = :scope")
    abstract fun observe(scope: String): Flow<SyncStateEntity?>

    @Query("SELECT * FROM sync_state ORDER BY scope")
    abstract fun observeAll(): Flow<List<SyncStateEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertIgnoring(state: SyncStateEntity): Long

    @Query(
        """
        UPDATE sync_state SET cursor = :cursor, last_hlc = MAX(last_hlc, :hlc), last_synced_at = :at,
            consecutive_failures = 0, updated_at = :at
        WHERE scope = :scope
        """,
    )
    protected abstract suspend fun advance(scope: String, cursor: String?, hlc: Long, at: Instant)

    /**
     * Persists a new resume cursor. Call inside the same transaction that stored the batch it covers (via
     * `DatabaseTransactionRunner`), so a crash can never skip or double-apply a batch.
     */
    @Transaction
    open suspend fun recordSuccess(scope: String, cursor: String?, hlc: Long, at: Instant) {
        insertIgnoring(SyncStateEntity(scope = scope, updatedAt = at))
        advance(scope, cursor, hlc, at)
    }

    @Query("UPDATE sync_state SET consecutive_failures = consecutive_failures + 1, updated_at = :at WHERE scope = :scope")
    protected abstract suspend fun bumpFailures(scope: String, at: Instant)

    @Transaction
    open suspend fun recordFailure(scope: String, at: Instant): Int {
        insertIgnoring(SyncStateEntity(scope = scope, updatedAt = at))
        bumpFailures(scope, at)
        return get(scope)?.consecutiveFailures ?: 0
    }

    @Query("DELETE FROM sync_state WHERE scope = :scope")
    abstract suspend fun reset(scope: String): Int
}
