package com.aether.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.aether.core.database.converter.CoreConverters
import com.aether.core.database.converter.EnumConverters
import com.aether.core.database.dao.DbMetaDao
import com.aether.core.database.entity.AttachmentEntity
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.DbMetaEntity
import com.aether.core.database.entity.DeviceEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.entity.OutboxEntity
import com.aether.core.database.entity.ReactionEntity
import com.aether.core.database.entity.ReadReceiptEntity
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
    ],
    version = AetherDatabase.VERSION,
    exportSchema = true,
)
@TypeConverters(CoreConverters::class, EnumConverters::class)
abstract class AetherDatabase : RoomDatabase() {
    abstract fun dbMetaDao(): DbMetaDao

    companion object {
        const val VERSION = 1
    }
}
