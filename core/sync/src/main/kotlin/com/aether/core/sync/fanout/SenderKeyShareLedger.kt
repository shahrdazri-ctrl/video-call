package com.aether.core.sync.fanout

import com.aether.core.common.id.Ulid
import com.aether.core.common.time.Clock
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.database.dao.DbMetaDao
import com.aether.core.database.entity.DbMetaEntity
import java.time.Instant

/**
 * Which devices hold our **current** chain of a distribution, so each SKDM is sent once per (chain, device) instead of
 * before every message. Stored in `db_meta` (inside SQLCipher): `keyId|epoch|user.device,user.device,…` — about 30
 * bytes per device, i.e. ~60 KB for a full 1,024-member group with two devices each.
 */
class SenderKeyShareLedger(private val meta: DbMetaDao, private val clock: Clock) {
    data class Share(val keyId: Int, val epoch: Long, val devices: Set<ProtocolAddress>)

    suspend fun load(distribution: Ulid): Share? = meta.get(key(distribution))?.value?.let(::decode)

    suspend fun store(distribution: Ulid, share: Share) {
        meta.put(DbMetaEntity(key(distribution), encode(share), Instant.ofEpochMilli(clock.nowMillis())))
    }

    private fun key(distribution: Ulid) = "$PREFIX$distribution"

    companion object {
        private const val PREFIX = "skey.share."

        internal fun encode(share: Share): String = buildString {
            append(share.keyId).append('|').append(share.epoch).append('|')
            share.devices.sortedWith(compareBy({ it.name }, { it.deviceId })).joinTo(this, ",") { "${it.name}.${it.deviceId}" }
        }

        /** Corrupt rows decode to `null`, which simply forces a rotation and a fresh distribution. */
        internal fun decode(value: String): Share? {
            val parts = value.split('|')
            if (parts.size != 3) return null
            val keyId = parts[0].toIntOrNull() ?: return null
            val epoch = parts[1].toLongOrNull() ?: return null
            val devices = if (parts[2].isEmpty()) {
                emptySet()
            } else {
                parts[2].split(',').mapNotNull { entry ->
                    val dot = entry.lastIndexOf('.')
                    val device = entry.substring(dot + 1).toIntOrNull()
                    if (dot <= 0 || device == null) null else runCatching { ProtocolAddress(entry.substring(0, dot), device) }.getOrNull()
                }.toSet()
            }
            return Share(keyId, epoch, devices)
        }
    }
}
