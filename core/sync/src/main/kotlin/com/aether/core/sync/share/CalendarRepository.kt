package com.aether.core.sync.share

import com.aether.core.common.id.Ulid
import com.aether.core.common.time.Clock
import com.aether.core.database.dao.ChatDao
import com.aether.core.database.dao.DbMetaDao
import com.aether.core.database.entity.DbMetaEntity
import com.aether.core.database.model.MessageType
import com.aether.core.database.model.OutboxKind
import com.aether.core.proto.WireIds.toUlidOrNull
import com.aether.core.proto.wire.CalendarInvite
import com.aether.core.proto.wire.calendarInvite
import com.aether.core.proto.wire.content
import com.aether.core.sync.chat.ChatAddressing
import com.aether.core.sync.chat.MessageRepository
import com.aether.core.sync.chat.OutgoingContent
import com.aether.core.sync.groups.ContentInterceptor
import com.aether.core.sync.groups.SelfUserId
import com.aether.core.sync.inbound.Opened
import com.aether.core.sync.outbox.OutboxProcessor
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

enum class RsvpResponse { GOING, MAYBE, DECLINED }

/** A shared event as the detail screen shows it, with every participant's latest answer. */
data class EventDetails(
    val messageId: Ulid,
    val chatId: Ulid,
    val event: CalendarEvent,
    val organizerUserId: String?,
    val isOrganizer: Boolean,
    val responses: Map<String, RsvpResponse>,
    val mine: RsvpResponse?,
)

@Serializable
private data class StoredRsvp(val response: RsvpResponse, val atMillis: Long)

/**
 * Phase 116 — calendar invites in chats. An invite is a message whose body is the RFC 5545 text (so it is searchable
 * and survives export); RSVPs travel as `Content.calendar` with only `event_uid` + `rsvp` set to the chat's members and
 * are kept per (chat, event) as last-writer-wins answers.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CalendarRepository(
    private val messages: MessageRepository,
    private val chats: ChatDao,
    private val meta: DbMetaDao,
    private val outbox: OutboxProcessor,
    private val addressing: ChatAddressing,
    private val self: SelfUserId,
    private val clock: Clock,
) {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), StoredRsvp.serializer())

    suspend fun send(chatId: Ulid, event: CalendarEvent): Ulid = messages.send(chatId, OutgoingContent.Event(event)).messageId

    fun observe(messageId: Ulid): Flow<EventDetails?> = messages.observeMessage(messageId).flatMapLatest { row ->
        val message = row?.message?.takeIf { it.type == MessageType.CALENDAR_EVENT }
        val event = message?.body?.let { Ics.parse(it) }
        if (message == null || event == null) {
            flowOf(null)
        } else {
            meta.observeValue(key(message.chatId, event.uid)).map { raw ->
                val me = self()
                val answers = decode(raw).mapValues { it.value.response }
                EventDetails(
                    messageId = message.id,
                    chatId = message.chatId,
                    event = event,
                    organizerUserId = message.senderUserId,
                    isOrganizer = message.isOutgoing,
                    responses = answers,
                    mine = answers[me],
                )
            }
        }
    }

    /** Answers an invite: stored locally, then sent to every member of the chat (the organizer included). */
    suspend fun respond(chatId: Ulid, messageId: Ulid, uid: String, response: RsvpResponse) {
        val now = clock.nowMillis()
        record(chatId, uid, self(), response, now)
        val route = addressing.route(chatId)
        if (route.recipients.isEmpty()) return
        val body = content {
            calendar = calendarInvite {
                eventUid = uid
                rsvp = response.toWire()
            }
            sentAt = now
        }.toByteArray()
        outbox.enqueue(outbox.newOperation(OutboxKind.EDIT, chatId, messageId, route.recipients, body, route.groupId))
    }

    /** A received RSVP. Always consumed: an RSVP is never a bubble. */
    internal suspend fun onRsvp(item: Opened.Decrypted, receivedAt: Instant): Boolean {
        val wire = item.content.calendar
        val response = wire.rsvp.toResponse() ?: return true
        val uid = wire.eventUid.takeIf { it.isNotBlank() } ?: return true
        val group = runCatching { item.envelope.groupId.toUlidOrNull() }.getOrNull()
        val chatId = group?.takeIf { chats.get(it) != null } ?: chats.findDirectChat(item.senderUser)?.id ?: return true
        val at = item.content.sentAt.takeIf { it > 0 } ?: receivedAt.toEpochMilli()
        record(chatId, uid, item.senderUser, response, at)
        return true
    }

    private suspend fun record(chatId: Ulid, uid: String, userId: String, response: RsvpResponse, atMillis: Long) = lock.withLock {
        val key = key(chatId, uid)
        val current = decode(meta.get(key)?.value)
        if ((current[userId]?.atMillis ?: Long.MIN_VALUE) >= atMillis) return@withLock
        val next = current + (userId to StoredRsvp(response, atMillis))
        meta.put(DbMetaEntity(key, json.encodeToString(serializer, next), Instant.ofEpochMilli(clock.nowMillis())))
    }

    private fun decode(raw: String?): Map<String, StoredRsvp> =
        raw?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    private fun key(chatId: Ulid, uid: String) = "calendar.rsvp.$chatId.$uid"

    private fun RsvpResponse.toWire(): CalendarInvite.Rsvp = when (this) {
        RsvpResponse.GOING -> CalendarInvite.Rsvp.ACCEPTED
        RsvpResponse.MAYBE -> CalendarInvite.Rsvp.TENTATIVE
        RsvpResponse.DECLINED -> CalendarInvite.Rsvp.DECLINED
    }

    private fun CalendarInvite.Rsvp.toResponse(): RsvpResponse? = when (this) {
        CalendarInvite.Rsvp.ACCEPTED -> RsvpResponse.GOING
        CalendarInvite.Rsvp.TENTATIVE -> RsvpResponse.MAYBE
        CalendarInvite.Rsvp.DECLINED -> RsvpResponse.DECLINED
        else -> null
    }
}

/** RSVPs are applied by [CalendarRepository]; invites fall through and become CALENDAR_EVENT bubbles. */
class CalendarRsvpInterceptor(private val repository: CalendarRepository) : ContentInterceptor {
    override suspend fun intercept(item: Opened.Decrypted, receivedAt: Instant): Boolean? {
        val content = item.content
        if (!content.hasCalendar() || content.calendar.rsvp == CalendarInvite.Rsvp.RSVP_UNSPECIFIED) return null
        return repository.onRsvp(item, receivedAt)
    }
}
