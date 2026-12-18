package com.aether.app.benchmark

import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.AttachmentEntity
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.entity.ReactionEntity
import com.aether.core.database.entity.UserEntity
import com.aether.core.database.model.AttachmentKind
import com.aether.core.database.model.ChatType
import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import com.aether.core.database.model.TransferState
import com.aether.core.database.model.toImmutableBytes
import com.aether.core.media.thumbhash.ThumbHashEncoder
import java.time.Duration
import java.time.Instant
import kotlin.random.Random

/**
 * The deterministic corpus the macrobenchmarks run against (phases 181-183). It exists only in the
 * `nonMinifiedRelease` and `benchmarkRelease` builds; debug and release never contain it.
 *
 * - [HOME_CHATS] one-to-one chats, each with a last message, unread counters and the occasional mute, for Home scroll.
 * - Two pinned conversations: [PROFILE_CHAT_ID] with [PROFILE_CHAT_MESSAGES] messages (the baseline-profile journey)
 *   and [SCROLL_CHAT_ID] with [SCROLL_CHAT_MESSAGES] messages for the jank benchmark. Both mix text of varying length,
 *   images that render from a ThumbHash placeholder, voice notes with waveforms, and reactions.
 *
 * The ids and the broadcast action are mirrored in `:benchmark` (`com.aether.benchmark.BenchmarkFixture`).
 */
object BenchmarkCorpus {
    const val ACTION_SEED = "com.aether.benchmark.action.SEED"
    const val RESULT_SEEDED = "seeded"
    const val RESULT_PRESENT = "present"

    const val HOME_CHATS = 200
    const val PROFILE_CHAT_MESSAGES = 1_000
    const val SCROLL_CHAT_MESSAGES = 10_000

    val PROFILE_CHAT_ID: Ulid = Ulid.parse("01BENCH0000000000000001000")
    val SCROLL_CHAT_ID: Ulid = Ulid.parse("01BENCH0000000000000010000")

    /** Per-message share of each content kind in the long conversations (the remainder is text). */
    const val IMAGE_SHARE = 0.15
    const val VOICE_SHARE = 0.10
    const val REACTION_SHARE = 0.20

    private val MESSAGE_SPACING: Duration = Duration.ofMinutes(7)
    private const val WAVEFORM_BARS = 48
    private const val THUMB_SIZE = 32
    private const val PALETTES = 8

    private val WORDS = (
        "the quick signal lands offline first then syncs when the link wakes up again bandwidth is scarce so every " +
            "byte counts we batch receipts compress frames and keep the queue moving tonight tomorrow maybe later " +
            "sounds good see you at the station bring the charger photos are uploading slowly on this network"
        ).split(' ')
    private val EMOJIS = listOf("👍", "❤️", "😂", "🔥", "🙏", "😮")

    /** One self-consistent set of rows; [selfId] is the registered account's user id. */
    class Corpus(
        val users: List<UserEntity>,
        val chats: List<ChatEntity>,
        val messages: List<MessageEntity>,
        val attachments: List<AttachmentEntity>,
        val reactions: List<ReactionEntity>,
    )

    fun plan(selfId: String, now: Instant, seed: Long = DEFAULT_SEED): Corpus {
        val random = Random(seed)
        val thumbHashes = List(PALETTES) { thumbHash(it) }
        val builder = Builder(selfId, now, random, thumbHashes)
        builder.conversation(PROFILE_CHAT_ID, "Profile journey", PROFILE_CHAT_MESSAGES, pinnedAt = now)
        builder.conversation(SCROLL_CHAT_ID, "Scroll journey", SCROLL_CHAT_MESSAGES, pinnedAt = now.minusSeconds(1))
        repeat(HOME_CHATS) { builder.homeChat(it) }
        return builder.build()
    }

    /** A smooth two-colour gradient per palette index, encoded with the production ThumbHash encoder. */
    internal fun thumbHash(palette: Int): ByteArray {
        val rgba = ByteArray(THUMB_SIZE * THUMB_SIZE * 4)
        val hueShift = palette * (256 / PALETTES)
        for (y in 0 until THUMB_SIZE) {
            for (x in 0 until THUMB_SIZE) {
                val i = (y * THUMB_SIZE + x) * 4
                rgba[i] = ((x * 8 + hueShift) and 0xFF).toByte()
                rgba[i + 1] = ((y * 8 + hueShift / 2) and 0xFF).toByte()
                rgba[i + 2] = ((255 - x * 4 - y * 4 + hueShift) and 0xFF).toByte()
                rgba[i + 3] = 0xFF.toByte()
            }
        }
        return ThumbHashEncoder.encode(THUMB_SIZE, THUMB_SIZE, rgba)
    }

    private class Builder(
        private val selfId: String,
        private val now: Instant,
        private val random: Random,
        private val thumbHashes: List<ByteArray>,
    ) {
        val users = ArrayList<UserEntity>()
        val chats = ArrayList<ChatEntity>()
        val messages = ArrayList<MessageEntity>()
        val attachments = ArrayList<AttachmentEntity>()
        val reactions = ArrayList<ReactionEntity>()
        private var idCounter = 0L

        fun conversation(chatId: Ulid, title: String, count: Int, pinnedAt: Instant) {
            val peer = peer(title)
            var last: MessageEntity? = null
            for (index in count - 1 downTo 0) {
                val at = now.minus(MESSAGE_SPACING.multipliedBy(index.toLong()))
                last = message(chatId, peer.id, at, mixed = true)
            }
            chats += chat(chatId, peer.id, last!!, pinnedAt = pinnedAt, unread = 0)
        }

        fun homeChat(index: Int) {
            val peer = peer("Contact ${(index + 1).toString().padStart(3, '0')}")
            val at = now.minus(Duration.ofMinutes(HOME_SPACING_MINUTES * (index + 1L)))
            val last = message(nextId(at), peer.id, at, mixed = false)
            chats += chat(
                id = last.chatId,
                peerId = peer.id,
                last = last,
                pinnedAt = null,
                unread = if (index % UNREAD_EVERY == 0) 1 + random.nextInt(MAX_UNREAD) else 0,
                muted = index % MUTED_EVERY == 0,
            )
        }

        fun build() = Corpus(users, chats, messages, attachments, reactions)

        private fun peer(name: String): UserEntity {
            val id = "bench-user-${users.size}"
            return UserEntity(id = id, displayName = name, isContact = true, createdAt = now, updatedAt = now).also { users += it }
        }

        private fun chat(
            id: Ulid,
            peerId: String,
            last: MessageEntity,
            pinnedAt: Instant?,
            unread: Int,
            muted: Boolean = false,
        ) = ChatEntity(
            id = id,
            type = ChatType.DIRECT,
            peerUserId = peerId,
            lastMessageId = last.id,
            lastMessageAt = last.timestamp,
            unreadCount = unread,
            pinnedAt = pinnedAt,
            mutedUntil = if (muted) Instant.ofEpochSecond(MUTED_FOREVER_EPOCH_SECONDS) else null,
            createdAt = last.timestamp,
            updatedAt = last.timestamp,
        )

        private fun message(chatId: Ulid, peerId: String, at: Instant, mixed: Boolean): MessageEntity {
            val outgoing = random.nextBoolean()
            val id = nextId(at)
            val roll = random.nextDouble()
            val type = when {
                !mixed -> MessageType.TEXT
                roll < IMAGE_SHARE -> MessageType.IMAGE
                roll < IMAGE_SHARE + VOICE_SHARE -> MessageType.VOICE_NOTE
                else -> MessageType.TEXT
            }
            val body = when (type) {
                MessageType.TEXT -> sentence(TEXT_LENGTHS[random.nextInt(TEXT_LENGTHS.size)])
                MessageType.IMAGE -> if (random.nextBoolean()) sentence(CAPTION_WORDS) else null
                else -> null
            }
            val entity = MessageEntity(
                id = id,
                chatId = chatId,
                senderUserId = if (outgoing) selfId else peerId,
                senderDeviceId = 1,
                isOutgoing = outgoing,
                type = type,
                body = body,
                status = if (outgoing) MessageStatus.READ else MessageStatus.RECEIVED,
                timestamp = at,
                serverTimestamp = at,
                receivedAt = at,
            )
            messages += entity
            when (type) {
                MessageType.IMAGE -> attachments += image(id, at)
                MessageType.VOICE_NOTE -> attachments += voice(id, at)
                else -> Unit
            }
            if (mixed && random.nextDouble() < REACTION_SHARE) react(id, peerId, at)
            return entity
        }

        private fun image(messageId: Ulid, at: Instant) = AttachmentEntity(
            id = nextId(at),
            messageId = messageId,
            kind = AttachmentKind.IMAGE,
            mimeType = "image/webp",
            sizeBytes = IMAGE_BYTES,
            width = if (random.nextBoolean()) LANDSCAPE.first else LANDSCAPE.second,
            height = if (random.nextBoolean()) LANDSCAPE.second else LANDSCAPE.first,
            thumbHash = thumbHashes[random.nextInt(thumbHashes.size)].toImmutableBytes(),
            transferState = TransferState.REMOTE,
            createdAt = at,
            updatedAt = at,
        )

        private fun voice(messageId: Ulid, at: Instant) = AttachmentEntity(
            id = nextId(at),
            messageId = messageId,
            kind = AttachmentKind.VOICE_NOTE,
            mimeType = "audio/ogg",
            sizeBytes = VOICE_BYTES,
            durationMs = VOICE_MIN_MS + random.nextLong(VOICE_RANGE_MS),
            waveform = ByteArray(WAVEFORM_BARS) { random.nextInt(WAVEFORM_MAX).toByte() }.toImmutableBytes(),
            transferState = TransferState.REMOTE,
            createdAt = at,
            updatedAt = at,
        )

        private fun react(messageId: Ulid, peerId: String, at: Instant) {
            val count = 1 + random.nextInt(EMOJIS.size / 2)
            EMOJIS.shuffled(random).take(count).forEachIndexed { i, emoji ->
                val reactor = if (i % 2 == 0) peerId else selfId
                reactions += ReactionEntity(messageId = messageId, reactorUserId = reactor, emoji = emoji, reactedAt = at)
            }
        }

        private fun sentence(words: Int): String =
            List(words) { WORDS[random.nextInt(WORDS.size)] }.joinToString(" ").replaceFirstChar(Char::uppercase)

        /** Time-ordered, collision-free ULIDs: the sequence number fills the random part. */
        private fun nextId(at: Instant): Ulid {
            val bytes = ByteArray(Ulid.BYTES)
            val millis = at.toEpochMilli()
            for (i in 0 until TIMESTAMP_BYTES) bytes[i] = (millis shr (BITS_PER_BYTE * (TIMESTAMP_BYTES - 1 - i))).toByte()
            val sequence = ++idCounter
            for (i in 0 until Long.SIZE_BYTES) bytes[Ulid.BYTES - 1 - i] = (sequence shr (BITS_PER_BYTE * i)).toByte()
            return Ulid.fromBytes(bytes)
        }
    }

    private const val DEFAULT_SEED = 181L
    private const val HOME_SPACING_MINUTES = 37L
    private const val UNREAD_EVERY = 3
    private const val MAX_UNREAD = 40
    private const val MUTED_EVERY = 11
    private const val MUTED_FOREVER_EPOCH_SECONDS = 253_402_300_799L
    private val TEXT_LENGTHS = intArrayOf(2, 4, 7, 12, 25, 60)
    private const val CAPTION_WORDS = 6
    private const val IMAGE_BYTES = 182_000L
    private val LANDSCAPE = 1600 to 1200
    private const val VOICE_BYTES = 24_000L
    private const val VOICE_MIN_MS = 2_000L
    private const val VOICE_RANGE_MS = 58_000L
    private const val WAVEFORM_MAX = 256
    private const val TIMESTAMP_BYTES = 6
    private const val BITS_PER_BYTE = 8
}
