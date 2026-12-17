package com.aether.core.sync.groups

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.common.wipe
import com.aether.core.crypto.primitives.Aead
import com.aether.core.crypto.primitives.AesGcm
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.database.dao.DbMetaDao
import com.aether.core.database.entity.DbMetaEntity
import com.aether.core.proto.wire.GroupEvent
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Kinds of entries in the Admin Action Log (Phase 111). Unknown kinds from newer clients decode as [OTHER]. */
@Serializable
enum class AdminAction {
    @SerialName("created")
    GROUP_CREATED,

    @SerialName("added")
    MEMBERS_ADDED,

    @SerialName("removed")
    MEMBER_REMOVED,

    @SerialName("role")
    ROLE_CHANGED,

    @SerialName("info")
    INFO_CHANGED,

    @SerialName("policy")
    POLICY_CHANGED,

    @SerialName("approved")
    JOIN_APPROVED,

    @SerialName("invite")
    INVITE_LINK_RESET,

    @SerialName("other")
    OTHER,
}

/** One decrypted log entry. [detail] is a short machine-oriented summary (a role name, a toggle mask), never content. */
@Serializable
data class AdminLogEntry(
    val id: String,
    val actor: String,
    val action: AdminAction,
    val targets: List<String> = emptyList(),
    val detail: String? = null,
    val atMillis: Long,
) {
    val at: Instant get() = Instant.ofEpochMilli(atMillis)
}

/**
 * Encrypted Admin Action Log (Phase 111).
 *
 * Each group has a 256-bit log key known only to its admins: created with the group, handed pairwise to every member
 * promoted to admin, never part of member snapshots. Every entry is sealed with AES-256-GCM (group id as associated
 * data, so an entry cannot be replayed into another group) and stored sealed, append-only, under
 * `filesDir/group_admin_logs/<group>.log`; entries are only decrypted to render them. Admins exchange new entries as
 * `ADMIN_LOG` group events, so every admin device converges on the same log.
 */
class GroupAdminLog(
    private val directory: File,
    private val meta: DbMetaDao,
    private val ulids: UlidGenerator,
    private val clock: Clock,
    private val dispatchers: AetherDispatchers,
) {
    private val revisions = MutableStateFlow(0L)
    private val lock = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = false
    }

    suspend fun hasKey(groupId: Ulid): Boolean = key(groupId)?.also { it.wipe() } != null

    /** The group's log key, created on first use (by the group's creator). The caller must wipe the result. */
    suspend fun ensureKey(groupId: Ulid): ByteArray = lock.withLock {
        key(groupId) ?: CryptoRandom.bytes(Aead.KEY_BYTES).also { storeKey(groupId, it) }
    }

    /** A copy of the group's log key for handing to a new admin, or `null` if we hold none. The caller must wipe it. */
    suspend fun exportKey(groupId: Ulid): ByteArray? = key(groupId)

    /** Installs a key received from an admin; an existing key is kept (the first one wins on every device). */
    suspend fun installKey(groupId: Ulid, key: ByteArray): Boolean = lock.withLock {
        if (key.size != Aead.KEY_BYTES || key(groupId)?.also { it.wipe() } != null) return@withLock false
        storeKey(groupId, key)
        revisions.value += 1
        true
    }

    /**
     * Seals and appends a new entry written by the local admin. Returns the sealed bytes to share with the other admins,
     * or `null` when this device does not hold the group's log key.
     */
    suspend fun record(
        groupId: Ulid,
        actor: String,
        action: AdminAction,
        targets: List<String> = emptyList(),
        detail: String? = null,
    ): ByteArray? {
        val entry = AdminLogEntry(
            id = ulids.next().toString(),
            actor = actor,
            action = action,
            targets = targets,
            detail = detail,
            atMillis = clock.nowMillis(),
        )
        val key = key(groupId) ?: return null
        return try {
            val sealed = AesGcm.seal(key, json.encodeToString(AdminLogEntry.serializer(), entry).encodeToByteArray(), groupId.toBytes())
            append(groupId, sealed)
            sealed
        } finally {
            key.wipe()
        }
    }

    /** Stores an entry sealed by another admin after checking it opens under our key and is new. */
    suspend fun ingest(groupId: Ulid, sealed: ByteArray, from: String): Boolean {
        val key = key(groupId) ?: return false
        val entry = try {
            decode(key, groupId, sealed)
        } finally {
            key.wipe()
        } ?: return false
        if (entry.actor != from) return false
        if (entries(groupId).any { it.id == entry.id }) return false
        append(groupId, sealed)
        return true
    }

    /** Newest first; empty when this device is not an admin of the group (no key). */
    fun observe(groupId: Ulid): Flow<List<AdminLogEntry>> = revisions.mapLatest { entries(groupId) }.distinctUntilChanged()

    /** Whether the local device can read the log of [groupId] (observes key installation). */
    fun observeReadable(groupId: Ulid): Flow<Boolean> = meta.observeValue(keyName(groupId)).map { it != null }.distinctUntilChanged()

    suspend fun entries(groupId: Ulid): List<AdminLogEntry> = withContext(dispatchers.io) {
        val key = key(groupId) ?: return@withContext emptyList()
        try {
            // Newest first: by the writer's timestamp, then (stable sort) by arrival order on this device.
            readSealed(groupId).mapNotNull { decode(key, groupId, it) }
                .distinctBy { it.id }
                .asReversed()
                .sortedByDescending { it.atMillis }
        } finally {
            key.wipe()
        }
    }

    private fun decode(key: ByteArray, groupId: Ulid, sealed: ByteArray): AdminLogEntry? = runCatching {
        json.decodeFromString(AdminLogEntry.serializer(), AesGcm.open(key, sealed, groupId.toBytes()).decodeToString())
    }.onFailure { SafeLogger.w(TAG) { "admin log entry rejected" } }.getOrNull()

    private suspend fun append(groupId: Ulid, sealed: ByteArray) = withContext(dispatchers.io) {
        lock.withLock {
            if (!directory.exists() && !directory.mkdirs()) throw IOException("cannot create admin log directory")
            val record = ByteArrayOutputStream().also { out ->
                DataOutputStream(out).use {
                    it.writeInt(sealed.size)
                    it.write(sealed)
                }
            }.toByteArray()
            file(groupId).appendBytes(record)
        }
        revisions.value += 1
    }

    private fun readSealed(groupId: Ulid): List<ByteArray> {
        val file = file(groupId)
        if (!file.isFile) return emptyList()
        val out = mutableListOf<ByteArray>()
        DataInputStream(file.inputStream().buffered()).use { input ->
            while (true) {
                val size = try {
                    input.readInt()
                } catch (_: EOFException) {
                    break
                }
                if (size !in 1..MAX_ENTRY_BYTES) break
                val bytes = ByteArray(size)
                try {
                    input.readFully(bytes)
                } catch (_: EOFException) {
                    break
                }
                out += bytes
            }
        }
        return out
    }

    private suspend fun key(groupId: Ulid): ByteArray? =
        meta.get(keyName(groupId))?.value?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }

    private suspend fun storeKey(groupId: Ulid, key: ByteArray) {
        meta.put(DbMetaEntity(keyName(groupId), Base64.getEncoder().encodeToString(key), Instant.ofEpochMilli(clock.nowMillis())))
    }

    private fun file(groupId: Ulid) = File(directory, "$groupId.log")

    private fun keyName(groupId: Ulid) = "$KEY_PREFIX$groupId"

    companion object {
        private const val TAG = "GroupAdminLog"
        const val KEY_PREFIX = "group.adminlog.key."
        const val MAX_ENTRY_BYTES = 16 * 1024
    }
}

/**
 * Applies `ADMIN_LOG` events: a log key handed over by an admin (we were promoted) and entries written by other admins.
 * Events from anyone the local state does not know as an admin are ignored.
 */
class AdminLogEventHandler(private val log: GroupAdminLog) : GroupEventHandler {
    override val types: Set<GroupEvent.Type> = setOf(GroupEvent.Type.ADMIN_LOG)

    override suspend fun apply(context: GroupEventContext): Boolean {
        if (!GroupPermissionEngine.isAdmin(context.senderRole)) return false
        val event = context.event
        var changed = false
        if (!event.adminLogKey.isEmpty) {
            val key = event.adminLogKey.toByteArray()
            try {
                changed = log.installKey(context.groupId, key)
            } finally {
                key.wipe()
            }
        }
        if (!event.adminLog.isEmpty) changed = log.ingest(context.groupId, event.adminLog.toByteArray(), context.sender) || changed
        return changed
    }
}
