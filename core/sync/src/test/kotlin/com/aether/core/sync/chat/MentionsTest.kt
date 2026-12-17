package com.aether.core.sync.chat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MentionsTest {
    private val members = listOf(
        MentionCandidate("u1", "Amara Okafor", "amara"),
        MentionCandidate("u2", "Björn Lindqvist", "bjorn"),
        MentionCandidate("u3", "Chen Wei", null),
        MentionCandidate("me", "Me Myself", "me"),
    )

    @Test
    fun `query is detected only at word boundaries before the cursor`() {
        assertEquals(MentionQuery(0, "am"), Mentions.queryAt("@am", 3))
        assertEquals(MentionQuery(6, ""), Mentions.queryAt("hello @", 7))
        assertNull(Mentions.queryAt("mail@example", 12))
        assertNull(Mentions.queryAt("@amara hi", 9))
        assertNull(Mentions.queryAt("", 0))
    }

    @Test
    fun `suggestions match names and usernames and offer everyone to admins only`() {
        val all = Mentions.suggestions(MentionQuery(0, ""), members, selfId = "me", allowEveryone = true)
        assertEquals(listOf(Mentions.EVERYONE, "u1", "u2", "u3"), all.map { it.userId })
        assertEquals(listOf("u3"), Mentions.suggestions(MentionQuery(0, "we"), members, "me", true).map { it.userId })
        assertEquals(listOf("u2"), Mentions.suggestions(MentionQuery(0, "bj"), members, "me", false).map { it.userId })
        assertEquals(listOf(Mentions.EVERYONE), Mentions.suggestions(MentionQuery(0, "ev"), members, "me", true).map { it.userId })
        assertEquals(emptyList<String>(), Mentions.suggestions(MentionQuery(0, "ev"), members, "me", false).map { it.userId })
    }

    @Test
    fun `inserting replaces the query and mentions survive trimming`() {
        val text = "  hi @am"
        val query = requireNotNull(Mentions.queryAt(text, text.length))
        val inserted = Mentions.insert(text, query, text.length, members[0])
        assertEquals("  hi @Amara Okafor ", inserted.text)
        assertEquals(inserted.text.length, inserted.cursor)
        assertEquals(OutgoingMention(5, 13, "u1"), inserted.mention)
        assertEquals(listOf(OutgoingMention(3, 13, "u1")), Mentions.forBody(inserted.text, listOf(inserted.mention)))
        assertEquals(emptyList<OutgoingMention>(), Mentions.forBody("  hi there", listOf(inserted.mention)))
    }
}
