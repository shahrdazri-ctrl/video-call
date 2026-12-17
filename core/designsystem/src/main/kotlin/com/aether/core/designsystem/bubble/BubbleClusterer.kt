package com.aether.core.designsystem.bubble

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/** Where a bubble sits inside a visual cluster of consecutive messages from one sender. */
enum class ClusterPosition {
    Single,
    Top,
    Middle,
    Bottom,
    ;

    /** Only the final bubble of a cluster carries the organic tail. */
    val hasTail: Boolean get() = this == Single || this == Bottom

    val joinsPrevious: Boolean get() = this == Middle || this == Bottom
    val joinsNext: Boolean get() = this == Top || this == Middle
}

/** Minimal message facts needed for clustering, in chronological order. */
@Immutable
data class ClusterInput(
    val senderId: String,
    val timestampMillis: Long,
    /** Forces a new cluster (day separator, unread divider, system event in between). */
    val breakBefore: Boolean = false,
)

/**
 * Spatial bubble grouping (master prompt §3): consecutive messages from the same sender sent within 90 seconds of
 * the previous one merge into a cluster.
 */
object BubbleClusterer {
    const val WINDOW_MILLIS: Long = 90_000L

    fun joins(previous: ClusterInput, current: ClusterInput, windowMillis: Long = WINDOW_MILLIS): Boolean =
        !current.breakBefore &&
            previous.senderId == current.senderId &&
            abs(current.timestampMillis - previous.timestampMillis) <= windowMillis

    fun cluster(messages: List<ClusterInput>, windowMillis: Long = WINDOW_MILLIS): ImmutableList<ClusterPosition> =
        messages.indices.map { i ->
            val prev = i > 0 && joins(messages[i - 1], messages[i], windowMillis)
            val next = i < messages.lastIndex && joins(messages[i], messages[i + 1], windowMillis)
            when {
                prev && next -> ClusterPosition.Middle
                prev -> ClusterPosition.Bottom
                next -> ClusterPosition.Top
                else -> ClusterPosition.Single
            }
        }.toImmutableList()
}

/** Geometry of chat bubbles; [outerRadius] is user-adjustable (Phase 038 corner-radius slider). */
@Immutable
data class BubbleGeometry(
    val outerRadius: Dp = 20.dp,
    val innerRadius: Dp = 6.dp,
    val clusterSpacing: Dp = 2.dp,
    val groupSpacing: Dp = 8.dp,
    val tailWidth: Dp = 7.dp,
    val tailHeight: Dp = 16.dp,
) {
    fun spacingAbove(position: ClusterPosition): Dp = if (position.joinsPrevious) clusterSpacing else groupSpacing
}

/** Corner radii resolved to physical sides. */
@Immutable
data class BubbleCorners(val topLeft: Dp, val topRight: Dp, val bottomRight: Dp, val bottomLeft: Dp) {
    companion object {
        /**
         * Sender-side corners tighten to [BubbleGeometry.innerRadius] where the bubble touches a cluster neighbour;
         * outgoing bubbles sit on the end side, mirrored under RTL. The tail corner is drawn square-ish
         * ([BubbleGeometry.innerRadius]) because the tail itself forms the curve.
         */
        fun resolve(position: ClusterPosition, isOutgoing: Boolean, isRtl: Boolean, geometry: BubbleGeometry): BubbleCorners {
            val outer = geometry.outerRadius
            val inner = geometry.innerRadius
            val senderTop = if (position.joinsPrevious) inner else outer
            val senderBottom = if (position.joinsNext || position.hasTail) inner else outer
            val senderOnRight = isOutgoing != isRtl
            return if (senderOnRight) {
                BubbleCorners(topLeft = outer, topRight = senderTop, bottomRight = senderBottom, bottomLeft = outer)
            } else {
                BubbleCorners(topLeft = senderTop, topRight = outer, bottomRight = outer, bottomLeft = senderBottom)
            }
        }
    }
}
