package com.aether.feature.home.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.home.model.FolderEditorUi
import com.aether.feature.home.model.FolderRule
import com.aether.feature.home.model.HomeUiState
import com.aether.feature.home.testing.HomeSamples
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Phase 086 — the custom folder editor dialog. Runs on the default Robolectric display: dialog windows never idle
 * under the native-graphics, fixed-size configuration the screen tests use.
 */
@RunWith(RobolectricTestRunner::class)
class FolderEditorTest {
    @get:Rule
    val rule = createComposeRule()

    private val log = mutableListOf<String>()

    private fun showWithEvents(state: HomeUiState) = rule.setContent {
        AetherTheme { HomeScreen(state, HomeSamples.actions(log), events = HomeSamples.events(log)) }
    }

    @Test
    fun theFolderEditorTogglesRulesSavesAndDeletes() {
        showWithEvents(HomeSamples.editing)
        rule.onNodeWithTag(HomeTestTags.FOLDER_EDITOR).assertIsDisplayed()
        rule.onNodeWithTag(HomeTestTags.rule("include", FolderRule.Groups)).assertIsSelected()
        rule.onNodeWithTag(HomeTestTags.rule("exclude", FolderRule.Muted)).assertIsSelected()
        rule.onNodeWithTag(HomeTestTags.rule("exclude", FolderRule.Archived)).assertDoesNotExist()
        rule.onNodeWithTag(HomeTestTags.rule("include", FolderRule.Muted)).performScrollTo().performClick()
        rule.onNodeWithTag(HomeTestTags.FOLDER_SAVE).performClick()
        rule.onNodeWithTag(HomeTestTags.FOLDER_DELETE).performClick()
        assertEquals(listOf("editor:Work:Groups+Muted:", "save", "delete"), log)
    }

    @Test
    fun aNewFolderNeedsANameAndARule() {
        showWithEvents(HomeSamples.groupsTab.copy(editor = FolderEditorUi(id = null)))
        rule.onNodeWithTag(HomeTestTags.FOLDER_SAVE).assertIsNotEnabled()
        rule.onNodeWithTag(HomeTestTags.FOLDER_DELETE).assertDoesNotExist()
        rule.onNodeWithTag(HomeTestTags.FOLDER_NAME).performTextInput("Friends")
        assertEquals(listOf("editor:Friends::"), log)
    }
}
