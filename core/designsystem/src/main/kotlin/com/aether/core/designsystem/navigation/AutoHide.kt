package com.aether.core.designsystem.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.sign

/** Accumulated scroll in one direction plus the resulting visibility. */
@Immutable
data class AutoHideAccumulator(val travelled: Float = 0f, val visible: Boolean = true)

/**
 * Pure hysteresis for auto-hiding chrome: content must travel [thresholdPx] in one direction before visibility
 * flips, and reversing direction resets the travel so small jitters never toggle the pill.
 */
object AutoHideLogic {
    fun step(state: AutoHideAccumulator, consumedDeltaY: Float, thresholdPx: Float): AutoHideAccumulator {
        if (consumedDeltaY == 0f) return state
        val sameDirection = state.travelled == 0f || sign(state.travelled) == sign(consumedDeltaY)
        val travelled = if (sameDirection) state.travelled + consumedDeltaY else consumedDeltaY
        return when {
            // Finger moves up → content scrolls towards older/lower items → hide.
            travelled <= -thresholdPx && state.visible -> AutoHideAccumulator(0f, visible = false)
            travelled >= thresholdPx && !state.visible -> AutoHideAccumulator(0f, visible = true)
            else -> AutoHideAccumulator(travelled, state.visible)
        }
    }
}

/** Nested-scroll driven visibility for floating chrome such as [AetherBottomNavPill]. */
@Stable
class NavPillAutoHideState internal constructor(private val thresholdPx: Float) {
    private var accumulator by mutableStateOf(AutoHideAccumulator())

    val visible: Boolean get() = accumulator.visible

    fun show() {
        accumulator = AutoHideAccumulator(0f, true)
    }

    val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            accumulator = AutoHideLogic.step(accumulator, consumed.y, thresholdPx)
            // Reaching the top of the list always reveals the chrome.
            if (available.y > 0f && !accumulator.visible) accumulator = AutoHideAccumulator(0f, true)
            return Offset.Zero
        }
    }
}

/** Attach `Modifier.nestedScroll(state.nestedScrollConnection)` to the scrolling container. */
@Composable
fun rememberNavPillAutoHideState(threshold: Dp = 24.dp): NavPillAutoHideState {
    val px = with(LocalDensity.current) { threshold.toPx() }
    return remember(px) { NavPillAutoHideState(px) }
}
