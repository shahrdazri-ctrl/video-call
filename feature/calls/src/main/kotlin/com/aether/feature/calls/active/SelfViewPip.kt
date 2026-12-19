package com.aether.feature.calls.active

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.motion.AetherMotion
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Resting corner of the self-view card (absolute, not mirrored in RTL: the camera preview is physical). */
enum class PipCorner(val left: Boolean, val top: Boolean) {
    TOP_LEFT(true, true),
    TOP_RIGHT(false, true),
    BOTTOM_LEFT(true, false),
    BOTTOM_RIGHT(false, false),
}

/** Pure geometry of the draggable self-view, unit-tested. All values in pixels. */
object PipSnap {
    /** How far (seconds of travel) a fling projects the card before choosing a corner. */
    const val PROJECTION_SECONDS = 0.18f

    data class Bounds(
        val width: Float,
        val height: Float,
        val cardWidth: Float,
        val cardHeight: Float,
        val margin: Float,
        val top: Float,
        val bottom: Float,
    )

    fun offsetOf(corner: PipCorner, b: Bounds): Offset {
        val x = if (corner.left) b.margin else b.width - b.cardWidth - b.margin
        val y = if (corner.top) b.top + b.margin else b.height - b.bottom - b.cardHeight - b.margin
        return Offset(x, y)
    }

    /** Corner nearest to where the card's centre would land after a fling at [velocity] (px/s). */
    fun nearest(position: Offset, velocity: Offset, b: Bounds): PipCorner {
        val cx = position.x + b.cardWidth / 2 + velocity.x * PROJECTION_SECONDS
        val cy = position.y + b.cardHeight / 2 + velocity.y * PROJECTION_SECONDS
        val left = cx < b.width / 2
        val top = cy < (b.top + b.height - b.bottom) / 2
        return PipCorner.entries.first { it.left == left && it.top == top }
    }
}

/**
 * The floating self-view card: drag anywhere, release to spring into the nearest corner (fling-aware). Corner choice
 * survives configuration changes. TalkBack users move it with custom actions.
 */
@Composable
fun DraggableSelfView(
    modifier: Modifier = Modifier,
    cardWidth: Dp = 104.dp,
    cardHeight: Dp = 152.dp,
    margin: Dp = 16.dp,
    topReserved: Dp = 96.dp,
    bottomReserved: Dp = 152.dp,
    moveLabel: (PipCorner) -> String,
    content: @Composable () -> Unit,
) {
    var corner by rememberSaveable { mutableStateOf(PipCorner.TOP_RIGHT) }
    val density = LocalDensity.current
    // Camera corners and finger deltas use physical screen coordinates, including on RTL devices.
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
        val bottom = minOf(bottomReserved, maxHeight * 0.5f)
        val room = (maxHeight - bottom - margin * 2).coerceAtLeast(0.dp)
        val top = minOf(topReserved, room * 0.35f)
        val scale = minOf(1f, (room - top) / cardHeight, (maxWidth - margin * 2) / cardWidth)
        if (scale <= 0f) return@BoxWithConstraints
        val bounds = with(density) {
            PipSnap.Bounds(
                width = constraints.maxWidth.toFloat(),
                height = constraints.maxHeight.toFloat(),
                cardWidth = (cardWidth * scale).toPx(),
                cardHeight = (cardHeight * scale).toPx(),
                margin = margin.toPx(),
                top = top.toPx(),
                bottom = bottom.toPx(),
            )
        }
        val offset = remember(bounds) {
            Animatable(PipSnap.offsetOf(corner, bounds), Offset.VectorConverter).apply {
                updateBounds(Offset.Zero, Offset(bounds.width - bounds.cardWidth, bounds.height - bounds.cardHeight))
            }
        }
        val scope = rememberCoroutineScope()
        LaunchedEffect(corner, bounds) { offset.animateTo(PipSnap.offsetOf(corner, bounds), AetherMotion.SwipeSnapSpring()) }
        Box(
            Modifier
                .absoluteOffset { IntOffset(offset.value.x.roundToInt(), offset.value.y.roundToInt()) }
                .size(cardWidth * scale, cardHeight * scale)
                .shadow(16.dp, RoundedCornerShape(20.dp))
                .clip(RoundedCornerShape(20.dp))
                .semantics {
                    customActions = PipCorner.entries.filter { it != corner }.map { target ->
                        CustomAccessibilityAction(moveLabel(target)) {
                            corner = target
                            true
                        }
                    }
                }
                .pointerInput(bounds) {
                    val tracker = VelocityTracker()
                    detectDragGestures(
                        onDragStart = { tracker.resetTracking() },
                        onDragEnd = {
                            val v = tracker.calculateVelocity()
                            val next = PipSnap.nearest(offset.value, Offset(v.x, v.y), bounds)
                            if (next == corner) {
                                scope.launch { offset.animateTo(PipSnap.offsetOf(next, bounds), AetherMotion.SwipeSnapSpring()) }
                            }
                            corner = next
                        },
                        onDragCancel = {
                            scope.launch { offset.animateTo(PipSnap.offsetOf(corner, bounds), AetherMotion.SwipeSnapSpring()) }
                        },
                    ) { change, drag ->
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, offset.value + change.position)
                        scope.launch { offset.snapTo(offset.value + drag) }
                    }
                },
        ) { content() }
    }
}
