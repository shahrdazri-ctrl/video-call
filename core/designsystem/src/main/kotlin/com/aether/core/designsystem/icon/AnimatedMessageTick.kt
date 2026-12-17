package com.aether.core.designsystem.icon

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.aether.core.designsystem.theme.AetherTheme

/** Delivery state of an outgoing message. */
enum class MessageTickStatus(val icon: AetherIcon) {
    Queued(AetherIcon.TickQueued),
    Sent(AetherIcon.TickSent),
    Delivered(AetherIcon.TickDelivered),
    Read(AetherIcon.TickRead),
    Failed(AetherIcon.TickFailed),
}

/** Splits a global 0..1 draw progress across consecutive strokes so they draw one after another. */
object StrokeDrawPlan {
    fun visibleLengths(lengths: List<Float>, progress: Float): List<Float> {
        val total = lengths.sum()
        var remaining = total * progress.coerceIn(0f, 1f)
        return lengths.map { length ->
            val visible = remaining.coerceIn(0f, length)
            remaining -= visible
            visible
        }
    }
}

/**
 * Message tick that draws its strokes on (path-measure trim) whenever the status advances, e.g. the second check
 * of "delivered" sweeps in after "sent". Under reduced motion the final state appears immediately.
 */
@Composable
fun AnimatedMessageTick(
    status: MessageTickStatus,
    modifier: Modifier = Modifier,
    tint: Color = tickTint(status),
    size: AetherIconSize = AetherIconSize.Compact,
    contentDescription: String? = null,
) {
    val motion = AetherTheme.motion
    val paths = remember(status) { status.icon.paths.map { PathParser().parsePathString(it).toPath() } }
    val lengths = remember(paths) { paths.map { path -> PathMeasure().apply { setPath(path, false) }.length } }
    val progress = remember(status) { Animatable(if (motion.reducedMotion) 1f else 0f) }
    LaunchedEffect(status, motion) { progress.animateTo(1f, motion.bubblePop()) }
    val measure = remember { PathMeasure() }
    val segment = remember { Path() }
    Canvas(
        modifier = modifier
            .size(size.size)
            .semantics { if (contentDescription != null) this.contentDescription = contentDescription },
    ) {
        val factor = this.size.minDimension / AetherIcons.VIEWPORT
        val stroke = Stroke(width = size.strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val visible = StrokeDrawPlan.visibleLengths(lengths, progress.value)
        scale(factor, pivot = Offset.Zero) {
            paths.forEachIndexed { index, path ->
                val length = visible[index]
                if (length <= 0f) return@forEachIndexed
                segment.reset()
                measure.setPath(path, false)
                measure.getSegment(0f, length.coerceAtLeast(MIN_DOT_LENGTH), segment, true)
                drawPath(segment, tint, style = stroke)
            }
        }
    }
}

private const val MIN_DOT_LENGTH = 0.01f

/** Default tick color per status for ticks drawn on an outgoing bubble. */
@Composable
fun tickTint(status: MessageTickStatus): Color {
    val colors = AetherTheme.colors
    return when (status) {
        MessageTickStatus.Read -> colors.tickRead
        MessageTickStatus.Failed -> colors.error
        else -> colors.onOutgoingBubbleSecondary
    }
}
