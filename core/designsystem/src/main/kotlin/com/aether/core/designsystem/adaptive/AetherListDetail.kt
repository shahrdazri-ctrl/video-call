package com.aether.core.designsystem.adaptive

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.HingeInfo
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.navigation.ThreePaneScaffoldNavigator
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.aether.core.designsystem.R
import com.aether.core.designsystem.theme.AetherTheme
import kotlinx.coroutines.launch

/** Coarse window class used by Aether screens to pick a layout. */
enum class AetherWindowClass {
    Compact,
    Medium,
    Expanded,
    ;

    companion object {
        fun from(sizeClass: WindowSizeClass): AetherWindowClass = when {
            sizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) -> Expanded
            sizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) -> Medium
            else -> Compact
        }
    }
}

/**
 * Hinge-aware pane directive. Two panes on expanded widths or whenever a separating vertical hinge splits the
 * display (book posture); the inter-pane spacer then grows to the physical hinge width so no content lands in the
 * fold, and occluding/separating hinge bounds are excluded from pane placement.
 */
object AetherPaneDirective {
    val DefaultSpacer: Dp = 24.dp
    val PreferredListWidth: Dp = 360.dp

    @OptIn(ExperimentalMaterial3AdaptiveApi::class)
    fun calculate(info: WindowAdaptiveInfo, density: Density): PaneScaffoldDirective {
        val hinges = info.windowPosture.hingeList.filter { it.isSeparating || it.isOccluding }
        val verticalHinge = hinges.firstOrNull { it.isVertical }
        val horizontalHinge = hinges.firstOrNull { !it.isVertical }
        val windowClass = AetherWindowClass.from(info.windowSizeClass)
        val panes = if (windowClass == AetherWindowClass.Expanded || verticalHinge != null) 2 else 1
        val tabletop = info.windowPosture.isTabletop && horizontalHinge != null
        return PaneScaffoldDirective(
            maxHorizontalPartitions = panes,
            horizontalPartitionSpacerSize = hingeAwareSpacer(verticalHinge, density, vertical = true),
            maxVerticalPartitions = if (tabletop) 2 else 1,
            verticalPartitionSpacerSize = hingeAwareSpacer(horizontalHinge, density, vertical = false),
            defaultPanePreferredWidth = PreferredListWidth,
            excludedBounds = hinges.map { it.bounds },
        )
    }

    /** Spacer equal to the hinge's physical thickness (never thinner than [DefaultSpacer]). */
    fun hingeAwareSpacer(hinge: HingeInfo?, density: Density, vertical: Boolean): Dp {
        if (hinge == null) return DefaultSpacer
        val thicknessPx = if (vertical) hinge.bounds.width else hinge.bounds.height
        return maxOf(with(density) { thicknessPx.toDp() }, DefaultSpacer)
    }

    /** Convenience for tests and previews: an [Rect] hinge descriptor. */
    fun hinge(bounds: Rect, vertical: Boolean, separating: Boolean = true, occluding: Boolean = false): HingeInfo =
        HingeInfo(bounds = bounds, isFlat = true, isVertical = vertical, isSeparating = separating, isOccluding = occluding)
}

@Composable
fun rememberAetherPaneDirective(): PaneScaffoldDirective {
    val info = currentWindowAdaptiveInfo()
    val density = LocalDensity.current
    return remember(info, density) { AetherPaneDirective.calculate(info, density) }
}

@Composable
fun currentAetherWindowClass(): AetherWindowClass = AetherWindowClass.from(currentWindowAdaptiveInfo().windowSizeClass)

/**
 * Selection/navigation state of an [AetherListDetail]. Wraps the (experimental) Material adaptive navigator so
 * callers depend only on Aether API.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Stable
class AetherListDetailState<T : Any> internal constructor(internal val navigator: ThreePaneScaffoldNavigator<T>) {
    /** Item shown in the detail pane, or null when only the list is active. */
    val selected: T? get() = navigator.currentDestination?.contentKey

    val canNavigateBack: Boolean get() = navigator.canNavigateBack()

    suspend fun select(item: T) = navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, item)

    suspend fun navigateBack(): Boolean = navigator.navigateBack()
}

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun <T : Any> rememberAetherListDetailState(): AetherListDetailState<T> {
    val navigator = rememberListDetailPaneScaffoldNavigator<T>(
        scaffoldDirective = rememberAetherPaneDirective(),
        initialDestinationHistory = listOf(ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.List)),
    )
    return remember(navigator) { AetherListDetailState(navigator) }
}

/**
 * Chat list + active conversation, side by side on tablets/unfolded foldables and stacked with animated pane
 * transitions on phones. System back pops the detail pane on single-pane layouts.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun <T : Any> AetherListDetail(
    listPane: @Composable (onSelect: (T) -> Unit) -> Unit,
    detailPane: @Composable (item: T) -> Unit,
    modifier: Modifier = Modifier,
    state: AetherListDetailState<T> = rememberAetherListDetailState(),
    emptyDetail: @Composable () -> Unit = { AetherEmptyDetail() },
) {
    val scope = rememberCoroutineScope()
    val navigator = state.navigator
    BackHandler(enabled = state.canNavigateBack) { scope.launch { state.navigateBack() } }
    ListDetailPaneScaffold(
        directive = navigator.scaffoldDirective,
        value = navigator.scaffoldValue,
        modifier = modifier,
        listPane = {
            AnimatedPane {
                listPane { item -> scope.launch { state.select(item) } }
            }
        },
        detailPane = {
            AnimatedPane {
                val item = state.selected
                if (item != null) detailPane(item) else emptyDetail()
            }
        },
    )
}

@Composable
fun AetherEmptyDetail(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.aether_list_detail_empty),
            style = AetherTheme.typography.title,
            color = AetherTheme.colors.inkSecondary,
        )
    }
}
