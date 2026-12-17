package com.aether.core.sync.share

import com.aether.core.common.id.Ulid
import com.aether.core.database.model.MessageType
import com.aether.core.sync.chat.OutgoingContent
import com.aether.core.sync.chat.VCard
import com.aether.core.sync.groups.GroupNetwork
import com.aether.core.sync.groups.NewGroup
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Phase 116 — calendar invites with RSVPs and lossless contact cards over the sealed group pipeline. */
@RunWith(RobolectricTestRunner::class)
class CalendarAndContactTest {
    private val net = GroupNetwork()
    private val alice = net.device("alice")
    private val bob = net.device("bob")
    private val carol = net.device("carol")

    private suspend fun group(): Ulid {
        net.connectAll()
        val id = alice.groups.createGroup(NewGroup("Book club", null, listOf(bob.userId, carol.userId)))
        net.deliverAll()
        return id
    }

    private val event = CalendarEvent(
        uid = "club-dec@aether",
        title = "December meetup",
        start = Instant.parse("2026-12-20T18:00:00Z"),
        end = Instant.parse("2026-12-20T20:00:00Z"),
        location = "Livraria Bertrand",
    )

    @Test
    fun `invites arrive as events and RSVPs converge for everyone`() = runBlocking<Unit> {
        val chat = group()
        val id = alice.calendar.send(chat, event)
        net.deliverAll()
        val received = requireNotNull(bob.db.messageDao().get(id))
        assertEquals(MessageType.CALENDAR_EVENT, received.type)
        assertEquals(event, Ics.parse(requireNotNull(received.body)))

        val bobView = requireNotNull(bob.calendar.observe(id).first())
        assertFalse(bobView.isOrganizer)
        assertEquals(alice.userId, bobView.organizerUserId)
        bob.calendar.respond(chat, id, event.uid, RsvpResponse.GOING)
        carol.calendar.respond(chat, id, event.uid, RsvpResponse.MAYBE)
        net.deliverAll()
        net.clock.advanceBy(1_000)
        bob.calendar.respond(chat, id, event.uid, RsvpResponse.DECLINED)
        net.deliverAll()

        val expected = mapOf(bob.userId to RsvpResponse.DECLINED, carol.userId to RsvpResponse.MAYBE)
        assertEquals(expected, requireNotNull(alice.calendar.observe(id).first()).responses)
        assertEquals(expected, requireNotNull(carol.calendar.observe(id).first()).responses)
        assertEquals(RsvpResponse.DECLINED, bob.calendar.observe(id).first()?.mine)
        // RSVPs never become bubbles.
        assertEquals(MessageType.CALENDAR_EVENT, alice.db.messageDao().get(id)?.type)
    }

    @Test
    fun `contact cards travel as full vCards`() = runBlocking<Unit> {
        val chat = group()
        val phones = listOf("+351 912 345 678", "+351 213 000 000")
        val card = OutgoingContent.Contact("Ana Silva", phones, listOf("ana@example.org"), null, "Aether, Lda")
        val id = alice.messages.send(chat, card).messageId
        net.deliverAll()
        val stored = bob.db.messageDao().getWithRelations(id)!!.contactCards.single()
        assertEquals("Ana Silva", stored.displayName)
        assertEquals("Aether, Lda", VCard.organization(stored.vcard))
        assertEquals(card.phoneNumbers, VCard.phoneNumbers(stored.vcard))
        assertTrue(stored.vcard.contains("N:Ana Silva;;;;"))
    }
}
