package com.aether.core.sync.discovery

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ContactLinkTest {
    private val id = "01HZY3J5X0T3V9G6M2Q8R4C7KD"

    @Test
    fun `links round-trip and never carry a phone number`() {
        val link = ContactLink(id, "ada_l")
        assertEquals("aether://contact?u=$id&n=ada_l", link.encode())
        assertEquals(link, ContactLink.parse(link.encode()))
        assertEquals(ContactLink(id, null), ContactLink.parse("aether://contact?u=$id"))
    }

    @Test
    fun `anything else is rejected`() {
        listOf(
            "https://contact?u=$id",
            "aether://chat?u=$id",
            "aether://contact?u=not-a-ulid",
            "aether://contact?n=ada",
            "aether://contact?u=$id&n=" + "a".repeat(300),
            "",
            "::::",
        ).forEach { assertNull(ContactLink.parse(it), it) }
    }
}
