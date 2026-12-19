package com.aether.feature.home.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.icon.AetherIcon
import com.aether.core.designsystem.icon.AetherIcons
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.theme.enamel
import com.aether.core.designsystem.theme.touchLight
import com.aether.feature.home.R
import com.aether.feature.home.model.FolderUi
import com.aether.feature.home.model.HomeTab
import kotlinx.collections.immutable.ImmutableList

/**
 * Phase 086 — horizontal filter pills: the built-in smart tabs, the user's folders (long-press to edit), the Vault
 * and a trailing "new folder" pill. Pills are tabs for accessibility (role, selected state, long-click label).
 */
@Composable
internal fun HomeTabs(
    selected: HomeTab,
    folders: ImmutableList<FolderUi>,
    events: HomeEvents,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    val edge = AetherTheme.colors.canvas
    Row(
        modifier
            .fillMaxWidth()
            .height(pillsHeight())
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .drawWithCache {
                val left = Brush.horizontalGradient(listOf(edge, Color.Transparent), endX = 28.dp.toPx())
                val right = Brush.horizontalGradient(listOf(Color.Transparent, edge), startX = size.width - 28.dp.toPx())
                onDrawWithContent {
                    drawContent()
                    val rtl = layoutDirection == LayoutDirection.Rtl
                    if (if (rtl) scroll.canScrollForward else scroll.canScrollBackward) drawRect(left)
                    if (if (rtl) scroll.canScrollBackward else scroll.canScrollForward) drawRect(right)
                }
            }
            .horizontalScroll(scroll)
            .selectableGroup()
            .padding(horizontal = 12.dp)
            .testTag(HomeTestTags.TABS),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HomeTab.BUILT_IN.forEach { tab ->
            Pill(builtInLabel(tab), selected == tab, HomeTestTags.tab(tab.key), onClick = { events.onSelectTab(tab) })
        }
        folders.forEach { folder ->
            val tab = HomeTab.Folder(folder.id)
            val label = listOfNotNull(folder.emoji, folder.name).joinToString(" ")
            Pill(
                label,
                selected == tab,
                HomeTestTags.tab(tab.key),
                onClick = { events.onSelectTab(tab) },
                onLongClick = { events.onEditFolder(folder.id) },
                longClickLabel = stringResource(R.string.home_folder_edit),
            )
        }
        Pill(
            stringResource(R.string.home_tab_vault),
            selected == HomeTab.Vault,
            HomeTestTags.tab(HomeTab.Vault.key),
            icon = AetherIcons.vector(AetherIcon.LockShield),
            onClick = { events.onSelectTab(HomeTab.Vault) },
        )
        Pill(
            stringResource(R.string.home_folder_new),
            selected = false,
            tag = HomeTestTags.NEW_FOLDER,
            icon = Icons.Filled.Add,
            role = Role.Button,
            onClick = events.onNewFolder,
        )
    }
}

@Composable
private fun builtInLabel(tab: HomeTab): String = stringResource(
    when (tab) {
        HomeTab.Unread -> R.string.home_tab_unread
        HomeTab.Personal -> R.string.home_tab_personal
        HomeTab.Groups -> R.string.home_tab_groups
        HomeTab.Channels -> R.string.home_tab_channels
        else -> R.string.home_tab_all
    },
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Pill(
    label: String,
    selected: Boolean,
    tag: String,
    icon: ImageVector? = null,
    role: Role = Role.Tab,
    onLongClick: (() -> Unit)? = null,
    longClickLabel: String? = null,
    onClick: () -> Unit,
) {
    val colors = AetherTheme.colors
    val shape = CircleShape
    val bringIntoView = remember { BringIntoViewRequester() }
    if (selected) {
        LaunchedEffect(Unit) {
            withFrameNanos { }
            bringIntoView.bringIntoView()
        }
    }
    Row(
        Modifier
            .bringIntoViewRequester(bringIntoView)
            .heightIn(min = PILL_HEIGHT)
            .then(if (selected) Modifier.enamel(shape) else Modifier.background(colors.surfaceElevated.copy(alpha = 0.68f), shape))
            .touchLight()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = longClickLabel)
            .semantics {
                this.role = role
                if (role == Role.Tab) this.selected = selected
            }
            .padding(PaddingValues(horizontal = 15.dp, vertical = 4.dp))
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (selected) colors.onAccent else colors.ink, modifier = Modifier.size(16.dp))
        }
        Text(label, style = AetherTheme.typography.label, color = if (selected) colors.onAccent else colors.ink, maxLines = 1)
    }
}

/** Height of the pill row; grows with the font scale so large text is never clipped. */
@Composable
internal fun pillsHeight(): Dp = PILLS_HEIGHT + PILLS_GROWTH * (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)

private val PILLS_HEIGHT = 52.dp
private val PILLS_GROWTH = 28.dp
private val PILL_HEIGHT = 36.dp
