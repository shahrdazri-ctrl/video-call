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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.aether.core.designsystem.glass.LocalAetherHazeState
import com.aether.core.designsystem.glass.aetherGlassSource
import com.aether.core.designsystem.glass.rememberAetherGlassState
import com.aether.core.designsystem.haptics.AetherHaptics
import com.aether.core.designsystem.haptics.HapticEvent
import com.aether.core.designsystem.haptics.rememberAetherHaptics
import com.aether.core.designsystem.navigation.AetherBottomNavPill
import com.aether.core.designsystem.navigation.AetherNavDestination
import com.aether.core.designsystem.navigation.DefaultAetherNavItems
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.theme.FlightMark
import com.aether.core.designsystem.theme.enamel
import com.aether.core.designsystem.theme.porcelain
import com.aether.core.designsystem.theme.touchLight
import com.aether.feature.home.R
import com.aether.feature.home.model.ChatRowUi
import com.aether.feature.home.model.ChatSwipeAction
import com.aether.feature.home.model.FolderEditorUi
import com.aether.feature.home.model.FolderRule
import com.aether.feature.home.model.HomeTab
import com.aether.feature.home.model.HomeUiState
import com.aether.feature.home.model.VaultUi
import kotlinx.coroutines.launch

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
    const val TABS = "home-tabs"
    const val PEEK = "home-peek"
    const val PEEK_SCRIM = "home-peek-scrim"
    const val PEEK_OPEN = "home-peek-open"
    const val PEEK_CLOSE = "home-peek-close"
    fun peekMessage(id: String) = "home-peek-message-$id"
    fun swipe(id: String) = "home-swipe-$id"
    const val NEW_FOLDER = "home-new-folder"
    const val FOLDER_EDITOR = "home-folder-editor"
    const val FOLDER_NAME = "home-folder-name"
    const val FOLDER_EMOJI = "home-folder-emoji"
    const val FOLDER_SAVE = "home-folder-save"
    const val FOLDER_DELETE = "home-folder-delete"
    const val FOLDER_EMPTY = "home-folder-empty"
    const val VAULT_GATE = "home-vault-gate"
    const val VAULT_PIN = "home-vault-pin"
    const val VAULT_UNLOCK = "home-vault-unlock"
    const val VAULT_ERROR = "home-vault-error"
    const val VAULT_LOCK = "home-vault-lock"
    fun tab(key: String) = "home-tab-$key"
    fun rule(kind: String, rule: FolderRule) = "home-rule-$kind-${rule.name}"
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
    val onNewChat: () -> Unit = onAddContact,
    val onStories: () -> Unit = onMyStory,
    val onCalls: () -> Unit = {},
    val onCommunities: () -> Unit = {},
)

/** Tab, folder and vault callbacks (Phase 086); navigation stays in [HomeActions]. */
class HomeEvents(
    val onSelectTab: (HomeTab) -> Unit = {},
    val onNewFolder: () -> Unit = {},
    val onEditFolder: (String) -> Unit = {},
    val onEditorChange: (FolderEditorUi) -> Unit = {},
    val onSaveFolder: () -> Unit = {},
    val onDeleteFolder: () -> Unit = {},
    val onDismissEditor: () -> Unit = {},
    val onVaultPin: (String) -> Unit = {},
    val onLockVault: () -> Unit = {},
    val onSwipe: (String, ChatSwipeAction) -> Unit = { _, _ -> },
    val onPeek: (String) -> Unit = {},
    val onClosePeek: () -> Unit = {},
    val onSetDark: (Boolean) -> Unit = {},
)

/**
 * The Home hub. The list scrolls under an illustrated top bar whose large title collapses into a compact bar as the
 * list moves (driven by the scroll position, so it is exact at any refresh rate); rows are keyed by chat id so
 * reordering animates without recomposing unrelated rows.
 */
@Composable
fun HomeScreen(
    state: HomeUiState,
    actions: HomeActions,
    modifier: Modifier = Modifier,
    events: HomeEvents = HomeEvents(),
    listState: LazyListState = rememberLazyListState(),
    header: @Composable () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val colors = AetherTheme.colors
    val haze = rememberAetherGlassState()
    val density = LocalDensity.current
    val collapseRange = with(density) { (EXPANDED - COLLAPSED).toPx() }
    val collapse = remember(listState, collapseRange) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f else (listState.firstVisibleItemScrollOffset / collapseRange).coerceIn(0f, 1f)
        }
    }
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val pills = pillsHeight()
    val haptics = rememberAetherHaptics()
    CompositionLocalProvider(LocalAetherHazeState provides haze) {
        Box(modifier.fillMaxSize().background(colors.canvas).testTag(HomeTestTags.ROOT)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().aetherGlassSource(haze).testTag(HomeTestTags.LIST),
                contentPadding = PaddingValues(
                    top = insets.calculateTopPadding() + EXPANDED + pills,
                    bottom = insets.calculateBottomPadding() + 112.dp,
                ),
            ) {
                item(key = "header") { header() }
                if (state.tab == HomeTab.Vault && state.vault == VaultUi.Unlocked) {
                    item(key = "vault-open") { VaultOpenBar(events.onLockVault) }
                }
                if (state.stories.isNotEmpty() || state.self != null) {
                    item(key = "stories") {
                        StoryStrip(state.self, state.stories, actions.onMyStory, actions.onOpenStory, Modifier.padding(vertical = 4.dp))
                    }
                }
                if (state.pinned.isNotEmpty()) {
                    item(key = "pinned-header") {
                        SectionHeader(stringResource(R.string.home_pinned), Modifier.testTag(HomeTestTags.PINNED_HEADER))
                    }
                    rows(state.pinned, actions, events, haptics)
                    item(key = "all-header") { SectionHeader(stringResource(R.string.home_all_chats)) }
                }
                rows(state.chats, actions, events, haptics)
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
                when {
                    state.showsVaultGate -> item(key = "vault-gate") { VaultGate(state.vault, events.onVaultPin) }
                    state.loading -> Unit
                    state.isEmpty && state.tab == HomeTab.All -> item(key = "empty") { EmptyState(actions.onNewChat) }
                    state.isEmpty -> item(key = "empty-filter") { FilterEmpty(state.tab) }
                }
            }
            TopBar(collapse, insets.calculateTopPadding(), pills, actions, events.onSetDark) {
                HomeTabs(state.tab, state.folders, events)
            }
            AetherBottomNavPill(
                items = DefaultAetherNavItems,
                centerAction = {
                    IconButton(
                        onClick = actions.onNewChat,
                        modifier = Modifier.size(54.dp).touchLight(depth = 0.14f).testTag(HomeTestTags.ADD_CONTACT).enamel(CircleShape),
                    ) {
                        Icon(Icons.Filled.Add, stringResource(R.string.home_new_chat), Modifier.size(30.dp), tint = colors.onAccent)
                    }
                },
                selected = AetherNavDestination.Chats,
                onSelect = {
                    when (it) {
                        AetherNavDestination.Chats -> {
                            events.onSelectTab(HomeTab.All)
                            scope.launch { listState.animateScrollToItem(0) }
                        }
                        AetherNavDestination.Stories -> actions.onStories()
                        AetherNavDestination.Calls -> actions.onCalls()
                        AetherNavDestination.Communities -> actions.onCommunities()
                    }
                },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = insets.calculateBottomPadding() + 4.dp),
            )
        }
    }
    state.editor?.let { FolderEditor(it, events) }
    state.peek?.let { peek ->
        QuickPeek(
            peek,
            onOpen = {
                events.onClosePeek()
                actions.onOpenChat(peek.chatId)
            },
            onDismiss = events.onClosePeek,
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.rows(
    rows: List<ChatRowUi>,
    actions: HomeActions,
    events: HomeEvents,
    haptics: AetherHaptics,
) {
    items(rows, key = { it.id }, contentType = { "chat" }) { row ->
        SwipeableChatRow(
            row,
            onClick = { actions.onOpenChat(row.id) },
            onLongClick = {
                haptics.perform(HapticEvent.SwipeReplyThreshold)
                events.onPeek(row.id)
            },
            onAction = { events.onSwipe(row.id, it) },
            haptics = haptics,
            modifier = Modifier.animateItem(),
        )
    }
}

@Composable
private fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text, style = AetherTheme.typography.labelSmall, color = AetherTheme.colors.inkSecondary)
        Box(
            Modifier.weight(1f).height(1.dp)
                .background(Brush.horizontalGradient(listOf(Color.Transparent, AetherTheme.colors.hairline))),
        )
    }
}

@Composable
private fun TopBar(
    collapse: State<Float>,
    topInset: Dp,
    pills: Dp,
    actions: HomeActions,
    onSetDark: (Boolean) -> Unit,
    tabs: @Composable () -> Unit,
) {
    val type = AetherTheme.typography
    val colors = AetherTheme.colors
    val fraction = collapse.value
    val height = lerp(EXPANDED, COLLAPSED, fraction)
    val headerHeight = topInset + height + pills
    Box(Modifier.fillMaxWidth().height(headerHeight).background(colors.canvas).testTag(HomeTestTags.TOP_BAR)) {
        if (fraction < 1f) {
            GardenPanorama(fraction)
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to colors.canvas.copy(alpha = 0.96f),
                    0.30f to colors.canvas.copy(alpha = 0.56f),
                    0.57f to Color.Transparent,
                    1f to colors.canvas.copy(alpha = 0.14f),
                ),
            ),
        )
        Row(
            Modifier.fillMaxWidth().padding(top = topInset).height(64.dp).padding(start = 20.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                stringResource(R.string.home_title),
                style = type.display.copy(
                    fontSize = lerp(type.display.fontSize, type.title.fontSize, fraction),
                    lineHeight = TextUnit.Unspecified,
                    shadow = Shadow(colors.canvas, blurRadius = 12f),
                ),
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() }.testTag(HomeTestTags.TITLE),
            )
            DaylightButton(onSetDark)
            BarAction(Icons.Filled.Search, stringResource(R.string.home_search), HomeTestTags.SEARCH, actions.onSearch)
            BarAction(Icons.Filled.Settings, stringResource(R.string.home_settings), HomeTestTags.SETTINGS, actions.onSettings)
        }
        Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(colors.canvas, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)),
        ) { tabs() }
    }
}

@Composable
private fun FilterEmpty(tab: HomeTab) {
    Text(
        stringResource(if (tab == HomeTab.Vault) R.string.home_vault_empty else R.string.home_folder_empty),
        style = AetherTheme.typography.body,
        color = AetherTheme.colors.inkSecondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(32.dp).testTag(HomeTestTags.FOLDER_EMPTY),
    )
}

@Composable
private fun BarAction(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.touchLight().testTag(tag).padding(3.dp).porcelain()) {
        Icon(icon, contentDescription = label, tint = AetherTheme.colors.ink)
    }
}

@Composable
private fun EmptyState(onNewChat: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(32.dp).testTag(HomeTestTags.EMPTY),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlightMark(Modifier.size(152.dp))
        Text(stringResource(R.string.home_empty_title), style = AetherTheme.typography.title, color = AetherTheme.colors.ink)
        Text(
            stringResource(R.string.home_empty_body),
            style = AetherTheme.typography.body,
            color = AetherTheme.colors.inkSecondary,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onNewChat) { Text(stringResource(R.string.home_new_chat)) }
    }
}

private val EXPANDED = 174.dp
private val COLLAPSED = 64.dp
