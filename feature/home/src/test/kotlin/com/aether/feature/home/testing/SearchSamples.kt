package com.aether.feature.home.testing

import com.aether.core.designsystem.avatar.AvatarUiModel
import com.aether.feature.home.model.ChatKind
import com.aether.feature.home.model.PreviewKind
import com.aether.feature.home.search.ChatResultUi
import com.aether.feature.home.search.MessageResultUi
import com.aether.feature.home.search.PersonResultUi
import com.aether.feature.home.search.SearchActions
import com.aether.feature.home.search.SearchFilter
import com.aether.feature.home.search.SearchUiState
import kotlinx.collections.immutable.persistentListOf

/** Deterministic search states for Compose tests and goldens (test source set only). */
object SearchSamples {
    val idle = SearchUiState()

    val results = SearchUiState(
        query = "engine",
        people = persistentListOf(
            PersonResultUi("ada", "Ada Lovelace", "ada", AvatarUiModel("ada", "Ada Lovelace"), "c-ada"),
            PersonResultUi("babbage", "Charles Babbage", null, AvatarUiModel("babbage", "Charles Babbage"), null),
        ),
        chats = persistentListOf(
            ChatResultUi("c-team", "Engine room", AvatarUiModel("c-team", "Engine room"), ChatKind.Group),
        ),
        messages = persistentListOf(
            MessageResultUi(
                id = "m1",
                chatId = "c-ada",
                chatTitle = "Ada Lovelace",
                sender = null,
                text = "The analytical engine weaves algebraic patterns",
                matches = persistentListOf(15..20),
                kind = PreviewKind.Text,
                time = "14:50",
            ),
            MessageResultUi(
                id = "m2",
                chatId = "c-team",
                chatTitle = "Engine room",
                sender = "Grace",
                text = "…the difference engine is back from the workshop",
                matches = persistentListOf(16..21),
                kind = PreviewKind.Text,
                time = "Tue",
            ),
            MessageResultUi("m3", "c-team", "Engine room", "Linus", "", persistentListOf(), PreviewKind.Photo, "12/03/26"),
        ),
    )

    val photos = SearchUiState(filter = SearchFilter.Photos, scopedTitle = "Engine room", messages = results.messages.subList(2, 3))

    val empty = SearchUiState(query = "quaternion")

    fun actions(log: MutableList<String> = mutableListOf()) = SearchActions(
        onBack = { log += "back" },
        onQuery = { log += "query:$it" },
        onFilter = { log += "filter:${it.name}" },
        onOpenChat = { chat, message -> log += "chat:$chat:$message" },
        onOpenPerson = { user, chat -> log += "person:$user:$chat" },
    )
}
