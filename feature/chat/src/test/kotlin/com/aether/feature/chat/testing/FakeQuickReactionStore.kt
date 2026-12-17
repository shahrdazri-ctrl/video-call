package com.aether.feature.chat.testing

import com.aether.feature.chat.data.QuickReactionStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

class FakeQuickReactionStore : QuickReactionStore {
    val quick = MutableStateFlow(QuickReactionStore.DEFAULT)
    val recent = MutableStateFlow<List<String>>(emptyList())
    override val quickReaction: Flow<String> = quick
    override val recents: Flow<List<String>> = recent

    override suspend fun setQuickReaction(emoji: String) {
        quick.value = emoji
    }

    override suspend fun recordUse(emoji: String) {
        recent.value = QuickReactionStore.pushRecent(recent.value, emoji)
    }
}
