package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import com.aether.core.database.model.DevicePlatform
import com.aether.core.database.model.ImmutableBytes
import java.time.Instant

/**
 * A device registered to a user (primary phone + up to 5 linked companions). Sessions and Sender Key
 * fan-out are addressed per `(userId, deviceId)`.
 */
@Entity(
    tableName = "devices",
    primaryKeys = ["user_id", "device_id"],
    foreignKeys = [
        ForeignKey(
            entity = UserEntity::class,
            parentColumns = ["id"],
            childColumns = ["user_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class DeviceEntity(
    @ColumnInfo(name = "user_id") val userId: String,
    @ColumnInfo(name = "device_id") val deviceId: Int,
    @ColumnInfo(name = "name") val name: String? = null,
    @ColumnInfo(name = "platform") val platform: DevicePlatform = DevicePlatform.UNKNOWN,
    @ColumnInfo(name = "registration_id") val registrationId: Int,
    @ColumnInfo(name = "identity_key") val identityKey: ImmutableBytes? = null,
    @ColumnInfo(name = "is_current_device") val isCurrentDevice: Boolean = false,
    @ColumnInfo(name = "linked_at") val linkedAt: Instant,
    @ColumnInfo(name = "last_active_at") val lastActiveAt: Instant? = null,
    /** Approximate city of the last session (Linked Devices screen); never precise coordinates. */
    @ColumnInfo(name = "last_location_hint") val lastLocationHint: String? = null,
    @ColumnInfo(name = "revoked_at") val revokedAt: Instant? = null,
)
