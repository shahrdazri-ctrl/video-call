package com.aether.feature.chat.conversation.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.icon.AetherIcon
import com.aether.core.designsystem.icon.AetherIcons
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.theme.cabochon
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Pure swipe-to-reply geometry (Phase 092), unit-tested. */
object SwipeReplyMath {
    /** Fraction of [maxTravel] at which releasing triggers a reply. */
    const val THRESHOLD_FRACTION = 0.5f

    /**
     * Rubber-band resistance: the bubble follows the finger 1:1 at first, then asymptotically approaches
     * [maxTravel] so it never escapes the row. Negative input (wrong direction) is clamped to 0.
     */
    fun resisted(raw: Float, maxTravel: Float): Float {
        if (raw <= 0f || maxTravel <= 0f) return 0f
        return maxTravel * (1f - 1f / (raw / maxTravel + 1f))
    }

    fun crossed(offset: Float, maxTravel: Float): Boolean = offset >= maxTravel * THRESHOLD_FRACTION
}

/**
 * Horizontal swipe-to-reply wrapper. The content is dragged toward the reading direction's end (right in LTR, left in
 * RTL) with spring resistance; a haptic tick fires once the reply threshold is crossed and releasing past it calls
 * [onReply]. The content snaps back with the shared swipe spring.
 */
@Composable
fun SwipeToReply(enabled: Boolean, onReply: () -> Unit, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val maxTravel = with(density) { MAX_TRAVEL.toPx() }
    val haptics = AetherTheme.haptics
    val motion = AetherTheme.motion
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val currentReply = rememberUpdatedState(onReply)
    val accent = AetherTheme.colors.accent
    Box(
        modifier.pointerInput(enabled, rtl, maxTravel) {
            if (!enabled) return@pointerInput
            var raw = 0f
            var armed = false
            detectHorizontalDragGestures(
                onDragStart = {
                    raw = 0f
                    armed = false
                },
                onDragEnd = {
                    if (armed) currentReply.value()
                    scope.launch { offset.animateTo(0f, motion.swipeSnap()) }
                },
                onDragCancel = { scope.launch { offset.animateTo(0f, motion.swipeSnap()) } },
                onHorizontalDrag = { change, dragAmount ->
                    raw += if (rtl) -dragAmount else dragAmount
                    if (raw > 0f) change.consume()
                    val next = SwipeReplyMath.resisted(raw, maxTravel)
                    val crossed = SwipeReplyMath.crossed(next, maxTravel)
                    if (crossed && !armed) haptics.onSwipeReplyThreshold()
                    armed = crossed
                    scope.launch { offset.snapTo(next) }
                },
            )
        },
    ) {
        val threshold = maxTravel * SwipeReplyMath.THRESHOLD_FRACTION
        // Do not allocate an icon, gradient or drawing layer for every idle message.
        val showing = remember { derivedStateOf { offset.value > 0f } }
        if (showing.value) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 6.dp)
                    .size(34.dp)
                    .graphicsLayer {
                        val progress = (offset.value / threshold).coerceIn(0f, 1f)
                        rotationZ = if (motion.reducedMotion) 0f else (1f - progress) * if (rtl) 42f else -42f
                        alpha = progress
                        scaleX = 0.6f + 0.4f * progress
                        scaleY = 0.6f + 0.4f * progress
                    }
                    .cabochon(CircleShape, raised = false)
                    .drawBehind {
                        val sweep = (offset.value / threshold).coerceIn(0f, 1f)
                        drawArc(accent, -90f, 360f * sweep, useCenter = false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AetherIcons.vector(AetherIcon.Reply),
                    contentDescription = null,
                    tint = AetherTheme.colors.ink,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Box(Modifier.absoluteOffset { IntOffset(((if (rtl) -1 else 1) * offset.value).roundToInt(), 0) }) { content() }
    }
}

private val MAX_TRAVEL = 84.dp
