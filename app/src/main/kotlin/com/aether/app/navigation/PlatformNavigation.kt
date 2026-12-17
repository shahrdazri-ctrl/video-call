package com.aether.app.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.aether.app.platform.picker.ChatPickerRoute
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.common.navigation.AetherNavigator

/** Destinations owned by `:app` itself: the platform surfaces' conversation picker (Phase 178). */
fun NavGraphBuilder.platformGraph(navigator: AetherNavigator) {
    composable<AetherDestination.ChatPicker> {
        ChatPickerRoute(
            onOpenChat = { chatId, voiceNote ->
                navigator.back()
                navigator.navigate(AetherDestination.Chat(chatId, startVoiceNote = voiceNote))
            },
            onBack = navigator::back,
        )
    }
}
