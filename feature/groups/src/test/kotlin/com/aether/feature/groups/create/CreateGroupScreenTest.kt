package com.aether.feature.groups.create

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.aether.feature.groups.testing.GroupSamples
import com.aether.feature.groups.testing.GroupsUnderTest
import com.aether.feature.groups.testing.RecordingCreateActions
import kotlinx.collections.immutable.toPersistentList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class CreateGroupScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val actions = RecordingCreateActions()

    @Test
    fun pickingContactsAndContinuing() {
        val state = CreateGroupUiState(
            contacts = GroupSamples.contacts.toPersistentList(),
            selected = GroupSamples.contacts.take(1).toPersistentList(),
        )
        rule.setContent { GroupsUnderTest { CreateGroupScreen(state, actions) } }
        rule.onNodeWithTag(CreateGroupTags.contact(GroupSamples.userId(2))).performClick()
        rule.onNodeWithTag(CreateGroupTags.SEARCH).performTextInput("da")
        rule.onNodeWithTag(CreateGroupTags.NEXT).performClick()
        assertEquals(listOf("toggle:${GroupSamples.userId(2)}", "query:da", "next"), actions.calls)
    }

    @Test
    fun createIsDisabledWithoutAValidName() {
        val state = CreateGroupUiState(
            step = CreateGroupStep.Details,
            selected = GroupSamples.contacts.take(2).toPersistentList(),
            name = "  ",
        )
        rule.setContent { GroupsUnderTest { CreateGroupScreen(state, actions) } }
        rule.onNodeWithTag(CreateGroupTags.CREATE).assertIsNotEnabled()
        rule.onNodeWithTag(CreateGroupTags.NAME).performTextInput("Book club")
        assertTrue(actions.calls.single().startsWith("name:"))
    }
}
