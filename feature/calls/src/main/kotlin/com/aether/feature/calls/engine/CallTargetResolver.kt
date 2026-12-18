package com.aether.feature.calls.engine

import androidx.compose.runtime.Immutable
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.hexToBytes
import com.aether.core.common.id.Ulid
import com.aether.core.database.dao.ChatDao
import com.aether.core.database.dao.GroupDao
import com.aether.core.database.dao.UserDao
import com.aether.core.database.model.ChatType
import com.aether.core.webrtc.session.LocalCallIdentity
import java.security.MessageDigest
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Who a "call" button in a chat reaches: the 1:1 peer, or the group's SFU room. */
sealed interface CallTarget {
    class Direct(val peerUserId: ByteArray) : CallTarget

    @Immutable
    class Group(val groupId: ByteArray, val title: String, val selfName: String) : CallTarget
}

/** Resolves chat ids (from [com.aether.core.common.navigation.AetherDestination] routes) into call targets. */
interface CallTargetResolver {
    /** `null` when the chat does not exist or cannot be called (channels, note to self). */
    suspend fun resolve(chatId: String): CallTarget?

    /** The push-to-talk room shared by every member of the chat, `null` when the chat cannot host one. */
    suspend fun pushToTalkRoom(chatId: String): ByteArray?

    /** Display name of a call participant id (`<userIdHex>:<deviceId>`), `null` when the account is unknown. */
    suspend fun participantName(participantId: String): String?
}

class RoomCallTargetResolver @Inject constructor(
    private val chats: ChatDao,
    private val groups: GroupDao,
    private val users: UserDao,
    private val identity: LocalCallIdentity,
    private val dispatchers: AetherDispatchers,
) : CallTargetResolver {
    override suspend fun resolve(chatId: String): CallTarget? = withContext(dispatchers.io) {
        val id = Ulid.parseOrNull(chatId) ?: return@withContext null
        val chat = chats.get(id) ?: return@withContext null
        when (chat.type) {
            ChatType.DIRECT -> chat.peerUserId?.let(CallRoomIds::userBytes)?.let(CallTarget::Direct)
            ChatType.GROUP -> {
                val group = groups.getByChat(id) ?: return@withContext null
                val self = users.observeSelf().first()?.displayName.orEmpty()
                CallTarget.Group(group.id.toBytes(), group.name, self)
            }
            else -> null
        }
    }

    override suspend fun pushToTalkRoom(chatId: String): ByteArray? = when (val target = resolve(chatId)) {
        is CallTarget.Group -> target.groupId
        is CallTarget.Direct -> CallRoomIds.directRoom(identity.userId, target.peerUserId)
        null -> null
    }

    override suspend fun participantName(participantId: String): String? = withContext(dispatchers.io) {
        val hex = participantId.substringBefore(':')
        val bytes = CallRoomIds.userBytes(hex) ?: return@withContext null
        val user = users.get(Ulid.fromBytes(bytes).toString()) ?: users.get(hex)
        user?.displayName
    }
}

/** Room-id derivations shared by both ends of a conversation. */
object CallRoomIds {
    private const val ROOM_BYTES = 16
    private const val HEX_ID_LENGTH = 32
    private val DIRECT_ROOM_LABEL = "aether-ptt-direct-v1".toByteArray()

    /**
     * Both members of a 1:1 chat must land in the same walkie-talkie room although their local chat ids differ, so
     * the room id is derived from the two account ids in canonical (sorted) order.
     */
    fun directRoom(a: ByteArray, b: ByteArray): ByteArray {
        val (first, second) = if (compare(a, b) <= 0) a to b else b to a
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(DIRECT_ROOM_LABEL)
        digest.update(first)
        digest.update(second)
        return digest.digest().copyOf(ROOM_BYTES)
    }

    /** Account id bytes from either stored form: 32 hex characters, or a 26-character ULID string. */
    fun userBytes(id: String): ByteArray? = when (id.length) {
        HEX_ID_LENGTH -> runCatching { id.hexToBytes() }.getOrNull()
        else -> Ulid.parseOrNull(id)?.toBytes()
    }

    private fun compare(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val diff = (a[i].toInt() and BYTE_MASK) - (b[i].toInt() and BYTE_MASK)
            if (diff != 0) return diff
        }
        return a.size - b.size
    }

    private const val BYTE_MASK = 0xFF
}
