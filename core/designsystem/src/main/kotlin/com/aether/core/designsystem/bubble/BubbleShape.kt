package com.aether.core.designsystem.bubble

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * Cluster-aware bubble outline with an organic cubic-Bézier tail. The shape's bounds include a [BubbleGeometry.tailWidth]
 * gutter on the sender side; the body is inset from it and the tail sweeps out into the gutter.
 */
@Immutable
class BubbleShape(
    private val position: ClusterPosition,
    private val isOutgoing: Boolean,
    private val geometry: BubbleGeometry,
    private val showTail: Boolean = position.hasTail,
) : Shape {

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val rtl = layoutDirection == LayoutDirection.Rtl
        val senderOnRight = isOutgoing != rtl
        val corners = BubbleCorners.resolve(position, isOutgoing, rtl, geometry)
        val gutter = geometry.tailWidth.toPx()
        val left = if (senderOnRight) 0f else gutter
        val right = if (senderOnRight) size.width - gutter else size.width
        val body = Path().apply {
            addRoundRect(
                RoundRect(
                    left = left,
                    top = 0f,
                    right = right,
                    bottom = size.height,
                    topLeftCornerRadius = CornerRadius(corners.topLeft.toPx()),
                    topRightCornerRadius = CornerRadius(corners.topRight.toPx()),
                    bottomRightCornerRadius = CornerRadius(corners.bottomRight.toPx()),
                    bottomLeftCornerRadius = CornerRadius(corners.bottomLeft.toPx()),
                ),
            )
        }
        if (!showTail) return Outline.Generic(body)
        val tail = tailPath(size, gutter, geometry.tailHeight.toPx().coerceAtMost(size.height))
        if (!senderOnRight) {
            tail.transform(Matrix().apply { translate(size.width, 0f); scale(-1f, 1f) })
        }
        Outline.Generic(Path.combine(PathOperation.Union, body, tail))
    }

    /** Tail for a sender on the right; mirrored for the left. */
    private fun Density.tailPath(size: Size, gutter: Float, tailHeight: Float): Path {
        val w = size.width
        val h = size.height
        val bodyRight = w - gutter
        val bodyOverlap = tailHeight * TAIL_BODY_OVERLAP
        return Path().apply {
            moveTo(bodyRight, h - tailHeight)
            // Outer flank: hugs the body, then flares out to the tip.
            cubicTo(bodyRight, h - tailHeight * 0.32f, bodyRight + gutter * 0.42f, h - 1.dp.toPx(), w, h)
            // Underside: sweeps back under the body for an organic, ink-drop finish.
            cubicTo(w - gutter * 1.25f, h, bodyRight - 2.dp.toPx(), h, bodyRight - bodyOverlap, h)
            lineTo(bodyRight - bodyOverlap, h - tailHeight)
            close()
        }
    }

    override fun equals(other: Any?): Boolean = other is BubbleShape &&
        other.position == position && other.isOutgoing == isOutgoing && other.geometry == geometry && other.showTail == showTail

    override fun hashCode(): Int {
        var result = position.hashCode()
        result = 31 * result + isOutgoing.hashCode()
        result = 31 * result + geometry.hashCode()
        return 31 * result + showTail.hashCode()
    }

    private companion object {
        const val TAIL_BODY_OVERLAP = 0.75f
    }
}
