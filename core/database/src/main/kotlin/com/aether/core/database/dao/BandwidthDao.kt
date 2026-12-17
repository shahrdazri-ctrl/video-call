package com.aether.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.aether.core.database.entity.BandwidthUsageEntity
import com.aether.core.database.model.BandwidthCategory
import com.aether.core.database.model.NetworkClass
import com.aether.core.database.relation.BandwidthCategoryTotal
import kotlinx.coroutines.flow.Flow

/** Bandwidth meter counters (Phase 075/173). */
@Dao
abstract class BandwidthDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertIgnoring(row: BandwidthUsageEntity): Long

    @Query(
        """
        UPDATE bandwidth_usage SET
            bytes_sent_wire = bytes_sent_wire + :sentWire, bytes_received_wire = bytes_received_wire + :receivedWire,
            bytes_sent_raw = bytes_sent_raw + :sentRaw, bytes_received_raw = bytes_received_raw + :receivedRaw
        WHERE day_epoch = :day AND category = :category AND network_class = :network
        """,
    )
    protected abstract suspend fun add(
        day: Long,
        category: BandwidthCategory,
        network: NetworkClass,
        sentWire: Long,
        receivedWire: Long,
        sentRaw: Long,
        receivedRaw: Long,
    )

    /** Atomically adds byte counts to the day's counter row (creating it on first use). */
    @Transaction
    open suspend fun record(
        day: Long,
        category: BandwidthCategory,
        network: NetworkClass,
        sentWire: Long,
        receivedWire: Long,
        sentRaw: Long,
        receivedRaw: Long,
    ) {
        require(sentWire >= 0 && receivedWire >= 0 && sentRaw >= 0 && receivedRaw >= 0) { "byte counts are non-negative" }
        insertIgnoring(BandwidthUsageEntity(day, category, network))
        add(day, category, network, sentWire, receivedWire, sentRaw, receivedRaw)
    }

    @Query("SELECT * FROM bandwidth_usage WHERE day_epoch BETWEEN :fromDay AND :toDay ORDER BY day_epoch, category, network_class")
    abstract fun observeRange(fromDay: Long, toDay: Long): Flow<List<BandwidthUsageEntity>>

    @Query(
        """
        SELECT category, SUM(bytes_sent_wire + bytes_received_wire) AS bytes_wire, SUM(bytes_sent_raw + bytes_received_raw) AS bytes_raw
        FROM bandwidth_usage WHERE day_epoch >= :fromDay
        GROUP BY category ORDER BY bytes_wire DESC
        """,
    )
    abstract fun observeTotalsByCategory(fromDay: Long): Flow<List<BandwidthCategoryTotal>>

    @Query("DELETE FROM bandwidth_usage WHERE day_epoch < :beforeDay")
    abstract suspend fun deleteBefore(beforeDay: Long): Int
}
