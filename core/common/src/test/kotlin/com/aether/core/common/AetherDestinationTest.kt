package com.aether.core.common

import com.aether.core.common.navigation.AetherDestination
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AetherDestinationTest {
    @Test
    fun `destinations round trip through serialization`() {
        val chat = AetherDestination.Chat(
            chatId = "01J0000000000000000000000A",
            focusMessageId = "01J0000000000000000000000B",
        )
        val json = Json.encodeToString(AetherDestination.Chat.serializer(), chat)
        assertEquals(chat, Json.decodeFromString(AetherDestination.Chat.serializer(), json))
        val fwd = AetherDestination.Forward(listOf("a", "b"))
        val encoded = Json.encodeToString(AetherDestination.Forward.serializer(), fwd)
        assertEquals(fwd, Json.decodeFromString(AetherDestination.Forward.serializer(), encoded))
    }
}
