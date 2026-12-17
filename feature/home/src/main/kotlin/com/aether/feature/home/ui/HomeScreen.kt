package com.aether.feature.home.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.aether.core.designsystem.glass.AetherGlassSurface
import com.aether.core.designsystem.glass.LocalAetherHazeState
import com.aether.core.designsystem.glass.aetherGlassSource
import com.aether.core.designsystem.glass.rememberAetherGlassState
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.home.R
import com.aether.feature.home.model.ChatRowUi
import com.aether.feature.home.model.HomeUiState

object HomeTestTags {
    const val ROOT = "home"
    const val LIST = "home-list"
    const val TOP_BAR = "home-top-bar"
    const val TITLE = "home-title"
    const val SEARCH = "home-search"
    const val ADD_CONTACT = "home-add-contact"
    const val SETTINGS = "home-settings"
    const val STORIES = "home-stories"
    const val MY_STORY = "home-my-story"
    const val PINNED_HEADER = "home-pinned"
    const val ARCHIVED = "home-archived"
    const val EMPTY = "home-empty"
    fun row(id: String) = "home-row-$id"
    fun preview(id: String) = "home-preview-$id"
    fun badge(id: String) = "home-badge-$id"
    fun story(id: String) = "home-story-$id"
}

class HomeActions(
    val onOpenChat: (String) -> Unit,
    val onSearch: () -> Unit,
    val onAddContact: () -> Unit,
    val onSettings: () -> Unit,
    val onMyStory: () -> Unit,
    val onOpenStory: (String) -> Unit,
    val onArchived: () -> Unit,
)

/**
 * The Home hub. The list scrolls under a frosted top bar whose large title collapses into a compact bar as the
 * list moves (driven by the scroll position, so it is exact at any refresh rate); rows are keyed by chat id so
 * reordering animates without recomposing unrelated rows.
 */
@Composable
fun HomeScreen(
    state: HomeUiState,
    actions: HomeActions,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    header: @Composable () -> Unit = {},
) {
    val colors = AetherTheme.colors
    val haze = rememberAetherGlassState()
    val density = LocalDensity.current
    val collapseRange = with(density) { (EXPANDED - COLLAPSED).toPx() }
    val collapse by remember(listState, collapseRange) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f else (listState.firstVisibleItemScrollOffset / collapseRange).coerceIn(0f, 1f)
        }
    }
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    CompositionLocalProvider(LocalAetherHazeState provides haze) {
        Box(modifier.fillMaxSize().background(colors.canvas).testTag(HomeTestTags.ROOT)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().aetherGlassSource(haze).testTag(HomeTestTags.LIST),
                contentPadding = PaddingValues(
                    top = insets.calculateTopPadding() + EXPANDED,
                    bottom = insets.calculateBottomPadding() + 24.dp,
                ),
            ) {
                item(key = "header") { header() }
                if (state.stories.isNotEmpty() || state.self != null) {
                    item(key = "stories") {
                        StoryStrip(state.self, state.stories, actions.onMyStory, actions.onOpenStory, Modifier.padding(vertical = 8.dp))
                    }
                }
                if (state.pinned.isNotEmpty()) {
                    item(key = "pinned-header") {
                        SectionHeader(stringResource(R.string.home_pinned), Modifier.testTag(HomeTestTags.PINNED_HEADER))
                    }
                    rows(state.pinned, actions)
                    item(key = "all-header") { SectionHeader(stringResource(R.string.home_all_chats)) }
                }
                rows(state.chats, actions)
                if (state.archivedCount > 0) {
                    item(key = "archived") {
                        Text(
                            stringResource(R.string.home_archived, state.archivedCount),
                            style = AetherTheme.typography.label,
                            color = colors.accent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = actions.onArchived)
                                .padding(16.dp)
                                .testTag(HomeTestTags.ARCHIVED),
                        )
                    }
                }
                if (state.isEmpty) item(key = "empty") { EmptyState() }
            }
            TopBar(collapse, insets.calculateTopPadding(), actions)
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.rows(rows: List<ChatRowUi>, actions: HomeActions) {
    items(rows, key = { it.id }, contentType = { "chat" }) { row ->
        ChatRow(row, onClick = { actions.onOpenChat(row.id) }, modifier = Modifier.animateItem())
    }
}

@Composable
private fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = AetherTheme.typography.labelSmall,
        color = AetherTheme.colors.inkSecondary,
        modifier = modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
private fun TopBar(collapse: Float, topInset: Dp, actions: HomeActions) {
    val type = AetherTheme.typography
    val colors = AetherTheme.colors
    val height = lerp(EXPANDED, COLLAPSED, collapse)
    AetherGlassSurface(
        modifier = Modifier.fillMaxWidth().height(topInset + height).testTag(HomeTestTags.TOP_BAR),
        shape = RectangleShape,
        tint = colors.surfaceGlass.copy(alpha = colors.surfaceGlass.alpha * collapse.coerceAtLeast(MIN_TINT)),
    ) {
        Box(Modifier.fillMaxSize().padding(top = topInset)) {
            Row(
                Modifier.align(Alignment.TopEnd).padding(end = 4.dp, top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                BarAction(Icons.Filled.Search, stringResource(R.string.home_search), HomeTestTags.SEARCH, actions.onSearch)
                BarAction(Icons.Filled.Add, stringResource(R.string.home_add_contact), HomeTestTags.ADD_CONTACT, actions.onAddContact)
                BarAction(Icons.Filled.Settings, stringResource(R.string.home_settings), HomeTestTags.SETTINGS, actions.onSettings)
            }
            // Interpolate the size only: the two styles mix em and sp letter spacing, which TextStyle.lerp rejects.
            val style: TextStyle = type.display.copy(
                fontSize = lerp(type.display.fontSize, type.title.fontSize, collapse),
                lineHeight = TextUnit.Unspecified,
            )
            Text(
                stringResource(R.string.home_title),
                style = style,
                color = colors.ink,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 16.dp, bottom = lerp(12.dp, 18.dp, collapse))
                    .semantics { heading() }
                    .testTag(HomeTestTags.TITLE),
            )
        }
    }
}

@Composable
private fun BarAction(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.testTag(tag)) {
        Icon(icon, contentDescription = label, tint = AetherTheme.colors.ink)
    }
}

@Composable
private fun EmptyState() {
    Column(
        Modifier.fillMaxWidth().padding(32.dp).testTag(HomeTestTags.EMPTY),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.home_empty_title), style = AetherTheme.typography.title, color = AetherTheme.colors.ink)
        Text(
            stringResource(R.string.home_empty_body),
            style = AetherTheme.typography.body,
            color = AetherTheme.colors.inkSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

private val EXPANDED = 112.dp
private val COLLAPSED = 64.dp
private const val MIN_TINT = 0.35f
