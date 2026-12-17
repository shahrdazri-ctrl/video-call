package com.aether.feature.home.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.home.model.HomeUiState
import com.aether.feature.home.testing.HomeSamples
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class HomeScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val log = mutableListOf<String>()

    private fun show(state: HomeUiState) = rule.setContent { AetherTheme { HomeScreen(state, HomeSamples.actions(log)) } }

    private fun preview(id: String) = rule.onNodeWithTag(HomeTestTags.preview(id), useUnmergedTree = true)

    @Test
    fun secondLinesShowActivityDraftsAndSenders() {
        show(HomeSamples.populated)
        preview("c-ada").assertTextEquals("typing…")
        preview("c-design").assertTextEquals("Grace: Photo · New palette")
        preview("c-grace").assertTextEquals("You: Shipped it.")
        preview("c-linus").assertTextEquals("Draft: Can we move the call to")
        rule.onNodeWithTag(HomeTestTags.LIST).performScrollToNode(hasTestTag(HomeTestTags.row("c-deleted")))
        preview("c-margaret").assertTextEquals("recording voice…")
        preview("c-deleted").assertTextEquals("Message deleted")
    }

    @Test
    fun pinnedSectionBadgesAndRowsAreAccessible() {
        show(HomeSamples.populated)
        rule.onNodeWithTag(HomeTestTags.PINNED_HEADER).assertIsDisplayed()
        rule.onNodeWithTag(HomeTestTags.badge("c-ada"), useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Ada Lovelace, typing…, 18:42, 3 unread").assertIsDisplayed().performClick()
        assertEquals(listOf("chat:c-ada"), log)
    }

    @Test
    fun topBarActionsAndStoriesNavigate() {
        show(HomeSamples.populated)
        rule.onNodeWithTag(HomeTestTags.SEARCH).performClick()
        rule.onNodeWithTag(HomeTestTags.ADD_CONTACT).performClick()
        rule.onNodeWithTag(HomeTestTags.SETTINGS).performClick()
        rule.onNodeWithTag(HomeTestTags.MY_STORY).performClick()
        rule.onNodeWithTag(HomeTestTags.story("u-ada")).performClick()
        rule.onNodeWithTag(HomeTestTags.LIST).performScrollToNode(hasTestTag(HomeTestTags.ARCHIVED))
        rule.onNodeWithTag(HomeTestTags.ARCHIVED).performClick()
        assertEquals(listOf("search", "add", "settings", "my-story", "story:u-ada", "archived"), log)
    }

    @Test
    fun theTopBarCollapsesAsTheListScrolls() {
        val many = (1..20).map { HomeSamples.row("c-$it", "Person $it") }
        show(HomeSamples.populated.copy(chats = (HomeSamples.populated.chats + many).toImmutableList()))
        val expanded = rule.onNodeWithTag(HomeTestTags.TOP_BAR).getUnclippedBoundsInRoot().let { it.bottom - it.top }
        rule.onNodeWithTag(HomeTestTags.LIST).performScrollToNode(hasTestTag(HomeTestTags.row("c-20")))
        val collapsed = rule.onNodeWithTag(HomeTestTags.TOP_BAR).getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertTrue("expanded=$expanded collapsed=$collapsed", expanded - collapsed >= 40.dp)
    }

    @Test
    fun emptyHomeInvitesToFindPeople() {
        show(HomeSamples.empty)
        rule.onNodeWithTag(HomeTestTags.EMPTY).assertIsDisplayed()
    }
}
