package com.aether.core.common.links

import com.aether.core.common.navigation.AetherDestination
import com.aether.core.common.navigation.AetherLinks
import com.aether.core.common.navigation.AetherLinks.Target
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class AetherLinksTest {
    private val host = "aether.example"
    private val chat = "01HZX3J5Q9V6T8W2K4M7N1P0RS"
    private val message = "01HZX3J5Q9V6T8W2K4M7N1P0RT"

    private fun destination(link: String) = (AetherLinks.parse(link, host) as? Target.Destination)?.destination

    @Test
    fun `custom scheme links map onto typed destinations`() {
        assertEquals(AetherDestination.Chat(chat), destination("aether://chat/$chat"))
        assertEquals(AetherDestination.Chat(chat, focusMessageId = message), destination("aether://chat/$chat?focusMessageId=$message"))
        assertEquals(AetherDestination.ContactInfo(chat), destination("aether://contact?u=$chat&n=ada_l"))
        assertEquals(AetherDestination.ContactInfo(chat), destination("aether://user/$chat"))
        assertEquals(AetherDestination.JoinGroup("Ab3-x_9Q"), destination("aether://join/Ab3-x_9Q"))
        assertEquals(AetherDestination.NewChat, destination("aether://new-chat"))
        assertEquals(AetherDestination.Camera(), destination("aether://camera"))
        assertEquals(Target.SavedMessages, AetherLinks.parse("aether://saved", host))
    }

    @Test
    fun `verified https links cover profiles and invites on the app link host only`() {
        assertEquals(AetherDestination.ContactInfo(chat), destination("https://aether.example/u/$chat"))
        assertEquals(AetherDestination.ContactInfo(chat), destination("https://AETHER.example:443/u/$chat"))
        assertEquals(AetherDestination.JoinGroup("Invite_42"), destination("https://aether.example/join/Invite_42"))
        assertNull(AetherLinks.parse("https://evil.example/u/$chat", host))
        assertNull(AetherLinks.parse("https://aether.example.evil.example/u/$chat", host))
        assertNull(AetherLinks.parse("https://aether.example:8443/u/$chat", host))
        assertNull(AetherLinks.parse("https://aether.example/u/$chat", null))
        assertNull(AetherLinks.parse("http://aether.example/u/$chat", host))
    }

    @Test
    fun `builders produce links the parser accepts`() {
        assertEquals(AetherDestination.Chat(chat, message), destination(AetherLinks.chat(chat, message)))
        assertEquals(AetherDestination.ContactInfo(chat), destination(AetherLinks.profile(host, chat)))
        assertEquals(AetherDestination.JoinGroup("Invite_42"), destination(AetherLinks.invite(host, "Invite_42")))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "aether://chat/not-a-ulid",
            "aether://chat/01HZX3J5Q9V6T8W2K4M7N1P0RS/extra",
            "aether://chat/01HZX3J5Q9V6T8W2K4M7N1P0RS?focusMessageId=nope",
            "aether://contact?n=ada",
            "aether://join/bad code",
            "aether://join/short",
            "aether://settings",
            "aether://camera/anything",
            "https://aether.example/chat/01HZX3J5Q9V6T8W2K4M7N1P0RS",
            "https://aether.example/u/01HZX3J5Q9V6T8W2K4M7N1P0RS/more",
            "intent://chat/01HZX3J5Q9V6T8W2K4M7N1P0RS",
            "javascript:alert(1)",
            "",
        ],
    )
    fun `malformed or foreign links are rejected`(link: String) {
        assertNull(AetherLinks.parse(link, host))
    }

    @Test
    fun `oversized links are rejected before parsing`() {
        assertNull(AetherLinks.parse("aether://join/" + "a".repeat(600), host))
    }
}
