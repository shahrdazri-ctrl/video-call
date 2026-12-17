package com.aether.core.sync.chat

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.time.Clock
import com.aether.core.database.dao.ChatDao
import com.aether.core.sync.selfsync.AccountStateSync
import com.aether.core.sync.selfsync.ChatStateChange
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Mute windows offered per chat (Phase 117). */
enum class MuteDuration(val duration: Duration?) {
    HOUR_1(Duration.ofHours(1)),
    HOURS_8(Duration.ofHours(8)),
    WEEK_1(Duration.ofDays(7)),

    /** Until unmuted by hand. */
    ALWAYS(null),
}

/** A chat's notification state as the mute screen shows it. */
data class MuteState(
    val mutedUntil: Instant?,
    val forever: Boolean,
    /** Still notify on @mentions (incl. @everyone) and direct replies while muted. */
    val notifyOnMentions: Boolean,
) {
    val muted: Boolean get() = mutedUntil != null

    companion object {
        val UNMUTED = MuteState(null, forever = false, notifyOnMentions = false)
    }
}

/**
 * Granular per-chat mute: 1 h / 8 h / 1 week / always, with the mention-and-reply override honoured by the message
 * notifier. Expired mutes read as unmuted everywhere (`muted_until <= now`), so nothing has to wake up to lift them.
 * Writes go through [AccountStateSync], so a mute set here follows the user to their linked devices (Phase 166).
 */
@Singleton
class ChatMuteRepository @Inject constructor(
    private val chats: ChatDao,
    private val accountState: AccountStateSync,
    private val clock: Clock,
    private val dispatchers: AetherDispatchers,
) {
    fun observe(chatId: Ulid): Flow<MuteState> = chats.observe(chatId).map { chat ->
        val until = chat?.mutedUntil?.takeIf { it.isAfter(now()) }
        if (until == null) MuteState.UNMUTED else MuteState(until, until >= FOREVER, chat.muteMentionsOverride)
    }

    suspend fun mute(chatId: Ulid, duration: MuteDuration, notifyOnMentions: Boolean): Boolean = withContext(dispatchers.io) {
        val until = duration.duration?.let { now().plus(it) } ?: FOREVER
        accountState.updateChat(chatId, ChatStateChange.Mute(until, notifyOnMentions))
    }

    /** Toggles the override without changing the mute window (no-op while unmuted). */
    suspend fun setMentionOverride(chatId: Ulid, notifyOnMentions: Boolean): Boolean = withContext(dispatchers.io) {
        val until = chats.get(chatId)?.mutedUntil?.takeIf { it.isAfter(now()) } ?: return@withContext false
        accountState.updateChat(chatId, ChatStateChange.Mute(until, notifyOnMentions))
    }

    suspend fun unmute(chatId: Ulid): Boolean = withContext(dispatchers.io) {
        accountState.updateChat(chatId, ChatStateChange.Mute(null, notifyOnMentions = false))
    }

    private fun now(): Instant = Instant.ofEpochMilli(clock.nowMillis())

    companion object {
        /** "Always" is stored as a far-future instant so every `muted_until > now` query treats it as muted. */
        val FOREVER: Instant = Instant.parse("9999-12-31T23:59:59Z")

        /** Whether a message should alert despite the chat's mute (pure; used by the notifier). */
        fun shouldNotify(mutedUntil: Instant?, now: Instant, notifyOnMentions: Boolean, addressesMe: Boolean): Boolean {
            val muted = mutedUntil != null && mutedUntil.isAfter(now)
            return !muted || (notifyOnMentions && addressesMe)
        }
    }
}
