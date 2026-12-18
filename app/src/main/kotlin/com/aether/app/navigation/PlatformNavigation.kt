package com.aether.app.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.aether.app.net.NetworkStatusRoute
import com.aether.app.platform.camera.CameraRoute
import com.aether.app.platform.picker.ChatPickerRoute
import com.aether.app.platform.picker.NewChatRoute
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.common.navigation.AetherNavigator

/**
 * Destinations owned by `:app` itself: the platform surfaces' conversation picker (Phase 178), and the targets of the
 * launcher shortcuts that no feature registers (Phase 179): "New chat" over the contact list and the in-app camera,
 * which composes `:core:media`'s camera with the share pipeline so captures reach any chat.
 */
fun NavGraphBuilder.platformGraph(navigator: AetherNavigator) {
    composable<AetherDestination.NetworkLab> { NetworkStatusRoute(onBack = navigator::back) }
    composable<AetherDestination.ChatPicker> {
        ChatPickerRoute(
            onOpenChat = { chatId, voiceNote ->
                navigator.back()
                navigator.navigate(AetherDestination.Chat(chatId, startVoiceNote = voiceNote))
            },
            onBack = navigator::back,
        )
    }
    composable<AetherDestination.NewChat> {
        NewChatRoute(
            onOpenChat = { chatId ->
                navigator.back()
                navigator.navigate(AetherDestination.Chat(chatId))
            },
            onAddContact = { navigator.navigate(AetherDestination.AddContact) },
            onBack = navigator::back,
        )
    }
    composable<AetherDestination.Camera> {
        CameraRoute(onNavigate = { navigator.navigate(it) }, onBack = navigator::back)
    }
}
