package com.aether.app.platform

import android.app.Application
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import com.aether.app.platform.picker.ChatPickerScreen
import com.aether.app.platform.picker.ChatPickerState
import com.aether.app.platform.picker.ChatPickerTags
import com.aether.app.platform.picker.ContactRow
import com.aether.app.platform.picker.NewChatScreen
import com.aether.app.platform.picker.NewChatState
import com.aether.app.platform.picker.PickerChat
import com.aether.app.platform.picker.SharePreview
import com.aether.core.designsystem.theme.AetherTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Phase 180 — Accessibility Test Framework gate for the :app platform screens (share picker, new chat). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PlatformAccessibilityChecksTest {
    val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ComposeHostActivityRule()).around(compose)

    private val chats = persistentListOf(PickerChat("c1", "Ada", isGroup = false), PickerChat("c2", "Climbers", isGroup = true))

    @Before
    fun enableChecks() = compose.enableAccessibilityChecks()

    @Test
    fun sharePickerPassesAtf() {
        compose.setContent {
            AetherTheme {
                ChatPickerScreen(
                    state = ChatPickerState(share = SharePreview("Trip photos", itemCount = 3), chats = chats, selected = "c1"),
                    onQuery = {},
                    onPick = {},
                    onSend = {},
                    onBack = {},
                )
            }
        }
        compose.onNodeWithTag(ChatPickerTags.LIST).tryPerformAccessibilityChecks()
    }

    @Test
    fun newChatPassesAtf() {
        val contacts = persistentListOf(ContactRow("ada", "Ada Lovelace", "ada"), ContactRow("grace", "Grace Hopper", null))
        compose.setContent {
            AetherTheme {
                NewChatScreen(state = NewChatState(contacts = contacts), onQuery = {}, onPick = {}, onAddContact = {}, onBack = {})
            }
        }
        compose.onRoot().tryPerformAccessibilityChecks()
    }
}
