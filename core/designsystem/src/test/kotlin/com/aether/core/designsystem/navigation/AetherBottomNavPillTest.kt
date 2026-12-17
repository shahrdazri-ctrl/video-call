package com.aether.core.designsystem.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.aether.core.designsystem.theme.AetherTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AetherBottomNavPillTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun selectingATabUpdatesSelectionAndAnnouncesUnread() {
        rule.setContent {
            AetherTheme {
                var selected by remember { mutableStateOf(AetherNavDestination.Chats) }
                AetherBottomNavPill(
                    items = persistentListOf(
                        AetherNavItem(AetherNavDestination.Chats, unreadCount = 3),
                        AetherNavItem(AetherNavDestination.Stories),
                        AetherNavItem(AetherNavDestination.Calls),
                        AetherNavItem(AetherNavDestination.Communities),
                    ),
                    selected = selected,
                    onSelect = { selected = it },
                )
            }
        }
        rule.onNodeWithContentDescription("Chats, 3 unread").assertIsSelected()
        rule.onNodeWithContentDescription("Calls").performClick()
        rule.onNodeWithContentDescription("Calls").assertIsSelected()
    }
}
