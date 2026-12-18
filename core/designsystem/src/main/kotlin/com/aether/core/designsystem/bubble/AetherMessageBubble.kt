package com.aether.core.designsystem.bubble

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.icon.AnimatedMessageTick
import com.aether.core.designsystem.icon.MessageTickStatus
import com.aether.core.designsystem.icon.tickTint
import com.aether.core.designsystem.theme.AetherPalette
import com.aether.core.designsystem.theme.AetherTheme
import kotlin.math.max

val LocalAetherBubbleGeometry = staticCompositionLocalOf { BubbleGeometry() }

/** Quoted message shown in the reply header strip. */
@Immutable
data class ReplyQuote(val author: String, val snippet: String)

/** Everything a bubble renders; built by the chat feature from Room rows. */
@Immutable
data class MessageBubbleUiModel(
    val id: String,
    val text: String,
    val isOutgoing: Boolean,
    val timestamp: String,
    val position: ClusterPosition,
    val tickStatus: MessageTickStatus? = null,
    val replyQuote: ReplyQuote? = null,
    val edited: Boolean = false,
    val editedLabel: String? = null,
)

private const val MAX_WIDTH_FRACTION = 0.8f

/**
 * Chat bubble: cluster-aware radii with an organic tail on the final bubble only, outgoing gradient fill, inner glow,
 * reply-quote strip and a timestamp/tick overlay that tucks inline after the last text line when it fits.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AetherMessageBubble(
    model: MessageBubbleUiModel,
    modifier: Modifier = Modifier,
    geometry: BubbleGeometry = LocalAetherBubbleGeometry.current,
    onLongPress: (() -> Unit)? = null,
    onReplyQuoteClick: (() -> Unit)? = null,
    media: (@Composable () -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = geometry.spacingAbove(model.position)),
        contentAlignment = if (model.isOutgoing) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        val interaction = if (onLongPress != null) {
            Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress)
        } else {
            Modifier
        }
        AetherBubbleSurface(
            position = model.position,
            isOutgoing = model.isOutgoing,
            geometry = geometry,
            modifier = Modifier
                .layout { measurable, constraints ->
                    val max = (constraints.maxWidth * MAX_WIDTH_FRACTION).toInt()
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = max))
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                .then(interaction),
        ) {
            Column(Modifier.width(IntrinsicSize.Max)) {
                model.replyQuote?.let { ReplyQuoteStrip(it, model.isOutgoing, onReplyQuoteClick) }
                media?.invoke()
                BubbleTextWithMeta(model)
            }
        }
    }
}

/** Bubble background (shape, fill, glow, hairline) around arbitrary [content]. */
@Composable
fun AetherBubbleSurface(
    position: ClusterPosition,
    isOutgoing: Boolean,
    modifier: Modifier = Modifier,
    geometry: BubbleGeometry = LocalAetherBubbleGeometry.current,
    content: @Composable () -> Unit,
) {
    val colors = AetherTheme.colors
    val shape = remember(position, isOutgoing, geometry) { BubbleShape(position, isOutgoing, geometry) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val tailOnRight = isOutgoing != rtl
    val gutter = geometry.tailWidth
    val fill: Brush = if (isOutgoing) {
        colors.outgoingBubbleBrush
    } else {
        Brush.verticalGradient(listOf(colors.incomingBubble, colors.incomingBubble.copy(alpha = 0.94f)))
    }
    val hairline = colors.palette == AetherPalette.AmoledPitch || !colors.isDark && !isOutgoing
    Box(
        modifier = modifier
            .shadow(4.dp, shape, clip = false)
            .clip(shape)
            .background(fill, shape)
            .then(if (hairline) Modifier.border(1.dp, colors.hairline, shape) else Modifier)
            .innerGlow(shape, if (isOutgoing) INNER_GLOW_OUTGOING else INNER_GLOW_INCOMING)
            .padding(
                start = if (tailOnRight) 0.dp else gutter,
                end = if (tailOnRight) gutter else 0.dp,
            ),
    ) {
        content()
    }
}

private const val INNER_GLOW_OUTGOING = 0.34f
private const val INNER_GLOW_INCOMING = 0.19f

/** Soft light along the inside of the top edge, fading downward; reads as a lit, slightly domed bubble. */
private fun Modifier.innerGlow(shape: androidx.compose.ui.graphics.Shape, alpha: Float): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val brush = Brush.verticalGradient(
        0f to Color.White.copy(alpha = alpha),
        (GLOW_FALLOFF.toPx() / size.height.coerceAtLeast(1f)).coerceIn(0.05f, 1f) to Color.White.copy(alpha = 0f),
    )
    val stroke = Stroke(width = 3.dp.toPx())
    onDrawWithContent {
        drawContent()
        drawOutline(outline, brush, style = stroke)
    }
}

private val GLOW_FALLOFF: Dp = 14.dp

@Composable
private fun ReplyQuoteStrip(quote: ReplyQuote, isOutgoing: Boolean, onClick: (() -> Unit)?) {
    val colors = AetherTheme.colors
    val ink = if (isOutgoing) colors.onOutgoingBubble else colors.onIncomingBubble
    val accent = if (isOutgoing) colors.onOutgoingBubble else colors.accent
    Row(
        modifier = Modifier
            .padding(start = 6.dp, end = 6.dp, top = 6.dp)
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(12.dp))
            .background(ink.copy(alpha = QUOTE_TINT))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(accent))
        Column(Modifier.padding(vertical = 6.dp).padding(end = 10.dp)) {
            Text(quote.author, style = AetherTheme.typography.labelSmall, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                quote.snippet,
                style = AetherTheme.typography.bodySmall,
                color = ink.copy(alpha = QUOTE_TEXT_ALPHA),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val QUOTE_TINT = 0.10f
private const val QUOTE_TEXT_ALPHA = 0.86f

@Composable
private fun BubbleTextWithMeta(model: MessageBubbleUiModel) {
    val colors = AetherTheme.colors
    val textColor = if (model.isOutgoing) colors.onOutgoingBubble else colors.onIncomingBubble
    val metaColor = if (model.isOutgoing) colors.onOutgoingBubbleSecondary else colors.onIncomingBubbleSecondary
    val layoutHolder = remember { arrayOfNulls<TextLayoutResult>(1) }
    val baseStyle = AetherTheme.typography.body
    val scale = AetherTheme.chatTextScale
    val bodyStyle = remember(baseStyle, scale) {
        if (scale == 1f) baseStyle else baseStyle.copy(fontSize = baseStyle.fontSize * scale, lineHeight = baseStyle.lineHeight * scale)
    }
    InlineMetaLayout(
        lastLayout = { layoutHolder[0] },
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
        text = {
            Text(
                text = model.text,
                style = bodyStyle,
                color = textColor,
                onTextLayout = { layoutHolder[0] = it },
            )
        },
        meta = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                if (model.edited && model.editedLabel != null) {
                    Text(model.editedLabel, style = AetherTheme.typography.timestamp, color = metaColor)
                }
                Text(model.timestamp, style = AetherTheme.typography.timestamp, color = metaColor)
                if (model.isOutgoing && model.tickStatus != null) {
                    AnimatedMessageTick(model.tickStatus, tint = tickTint(model.tickStatus))
                }
            }
        },
    )
}

/** Pure placement rule for the timestamp overlay, unit-tested. */
object InlineMeta {
    /** Returns true when [metaWidth] fits after a last line of [lastLineWidth] within [maxWidth]. */
    fun fitsInline(lastLineWidth: Int, metaWidth: Int, gap: Int, maxWidth: Int): Boolean = lastLineWidth + gap + metaWidth <= maxWidth
}

@Composable
private fun InlineMetaLayout(
    lastLayout: () -> TextLayoutResult?,
    modifier: Modifier,
    text: @Composable () -> Unit,
    meta: @Composable () -> Unit,
) {
    Layout(contents = listOf(text, meta), modifier = modifier) { (textMeasurables, metaMeasurables), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val textPlaceable = textMeasurables.first().measure(loose)
        val metaPlaceable = metaMeasurables.first().measure(loose)
        val gap = META_GAP.roundToPx()
        val layoutResult = lastLayout()
        val lastLineWidth = layoutResult?.let {
            val last = it.lineCount - 1
            (it.getLineRight(last) - it.getLineLeft(last)).toInt()
        } ?: textPlaceable.width
        val inline = InlineMeta.fitsInline(lastLineWidth, metaPlaceable.width, gap, constraints.maxWidth)
        val width = if (inline) {
            max(textPlaceable.width, lastLineWidth + gap + metaPlaceable.width)
        } else {
            max(textPlaceable.width, metaPlaceable.width)
        }.coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = if (inline) {
            max(textPlaceable.height, metaPlaceable.height)
        } else {
            textPlaceable.height + metaPlaceable.height
        }
        layout(width, height) {
            textPlaceable.placeRelative(0, 0)
            metaPlaceable.placeRelative(width - metaPlaceable.width, height - metaPlaceable.height)
        }
    }
}

private val META_GAP = 8.dp
