package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aether.core.database.model.ImmutableBytes
import java.time.Instant

/**
 * A person known to this device: contacts, group co-members, channel authors, and the local account
 * ([isSelf]). [id] is the server-assigned opaque account id.
 */
@Entity(
    tableName = "users",
    indices = [
        Index(value = ["username"], unique = true),
        Index(value = ["is_contact", "display_name"]),
    ],
)
data class UserEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "username") val username: String? = null,
    @ColumnInfo(name = "display_name") val displayName: String,
    /** E.164 number from the local address book; only ever stored inside the encrypted database. */
    @ColumnInfo(name = "phone_e164") val phoneE164: String? = null,
    @ColumnInfo(name = "about") val about: String? = null,
    @ColumnInfo(name = "avatar_remote_id") val avatarRemoteId: String? = null,
    @ColumnInfo(name = "avatar_thumb_hash") val avatarThumbHash: ImmutableBytes? = null,
    @ColumnInfo(name = "avatar_local_path") val avatarLocalPath: String? = null,
    /** Current long-term identity public key (Ed25519/X25519) used for Safety Numbers. */
    @ColumnInfo(name = "identity_key") val identityKey: ImmutableBytes? = null,
    @ColumnInfo(name = "identity_verified") val identityVerified: Boolean = false,
    @ColumnInfo(name = "is_contact") val isContact: Boolean = false,
    @ColumnInfo(name = "is_blocked") val isBlocked: Boolean = false,
    @ColumnInfo(name = "is_self") val isSelf: Boolean = false,
    @ColumnInfo(name = "is_close_friend") val isCloseFriend: Boolean = false,
    @ColumnInfo(name = "last_seen_at") val lastSeenAt: Instant? = null,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)
