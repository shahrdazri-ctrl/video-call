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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aether.core.designsystem.icon.AetherIcon
import com.aether.core.designsystem.icon.AetherIcons
import com.aether.core.designsystem.icon.AnimatedMessageTick
import com.aether.core.designsystem.icon.MessageTickStatus
import com.aether.core.designsystem.icon.tickTint
import com.aether.core.designsystem.theme.AetherPalette
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.theme.touchLight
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
            cacheText = media == null && model.text.length <= 512,
            modifier = Modifier
                .layout { measurable, constraints ->
                    val max = (constraints.maxWidth * MAX_WIDTH_FRACTION).toInt()
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = max))
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                .then(interaction),
        ) {
            // InlineMetaLayout already computes the exact width of an ordinary text message.
            // Only multi-part bubbles need intrinsic measurement to align their children.
            if (model.replyQuote == null && media == null && model.text.isNotEmpty()) {
                BubbleTextWithMeta(model)
            } else {
                Column(Modifier.width(IntrinsicSize.Max)) {
                    model.replyQuote?.let { ReplyQuoteStrip(it, model.isOutgoing, onReplyQuoteClick) }
                    media?.invoke()
                    BubbleTextWithMeta(model)
                }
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
    cacheText: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = AetherTheme.colors
    val shape = remember(position, isOutgoing, geometry) { BubbleShape(position, isOutgoing, geometry) }
    val gutter = geometry.tailWidth
    val dark = colors.isDark
    val fill = when {
        colors.palette != AetherPalette.ObsidianVelvet && colors.palette != AetherPalette.PorcelainStudio ->
            if (isOutgoing) colors.outgoingBubbleBrush else Brush.verticalGradient(listOf(colors.incomingBubble, colors.surface))
        dark && isOutgoing -> Brush.linearGradient(
            listOf(Color(0xFF008477), Color(0xFF047577), Color(0xFF07506F)),
        )
        isOutgoing -> Brush.linearGradient(
            listOf(Color(0xFF82DDD1), Color(0xFFAFF6E2), Color(0xFFCCF6F4)),
        )
        dark -> Brush.linearGradient(listOf(Color(0xF5355366), Color(0xF3223B53), Color(0xF117293F)))
        else -> Brush.linearGradient(listOf(Color(0xFFFFFCF4), Color(0xFFFFFEFD), Color(0xFFF7EBDC)))
    }
    Box(
        modifier = modifier
            .touchLight(shape, depth = 0.032f)
            .shadow(6.dp, shape, clip = false)
            // Keep motion and shadow outside the retained text layer. Media and large
            // messages draw directly so they cannot allocate an unbounded texture.
            .graphicsLayer {
                this.shape = shape
                clip = true
                if (cacheText && size.width * size.height <= 320_000f) {
                    compositingStrategy = CompositingStrategy.Offscreen
                }
            }
            .mineralSurface(shape, fill, dark, isOutgoing)
            .padding(start = if (isOutgoing) 0.dp else gutter, end = if (isOutgoing) gutter else 0.dp),
    ) {
        content()
    }
}

/** Reflected skylight along the curve and a narrow darker lip give a continuous edge even around the tail. */
private fun Modifier.mineralSurface(shape: Shape, fill: Brush, dark: Boolean, outgoing: Boolean) = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val reflected = if (outgoing) Color(0xFF8FFFE1) else Color(0xFFFFDC9E)
    val rim = Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.86f),
        0.22f to reflected.copy(alpha = 0.46f),
        0.6f to Color.White.copy(alpha = 0.10f),
        1f to reflected.copy(alpha = 0.66f),
    )
    val depth = Brush.verticalGradient(
        0f to Color.White.copy(alpha = if (dark) 0.23f else 0.5f),
        0.13f to Color.Transparent,
        0.85f to Color.Transparent,
        1f to Color(0x29032636),
    )
    val glow = Brush.radialGradient(
        listOf(reflected.copy(alpha = if (dark) 0.10f else 0.25f), Color.Transparent),
        center = Offset(size.width * 0.20f, -size.height * 0.35f),
        radius = size.width.coerceAtLeast(1f) * 0.6f,
    )
    val line = Stroke(1.45.dp.toPx())
    onDrawBehind {
        drawRect(fill)
        drawRect(depth)
        drawRect(glow)
        drawOutline(outline, rim, style = line)
    }
}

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
            .background(Brush.horizontalGradient(listOf(ink.copy(alpha = 0.045f), ink.copy(alpha = 0.16f))))
            .border(0.7.dp, ink.copy(alpha = 0.17f), RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(accent))
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(quote.author, style = AetherTheme.typography.labelSmall, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                quote.snippet,
                style = AetherTheme.typography.bodySmall,
                color = ink.copy(alpha = QUOTE_TEXT_ALPHA),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            AetherIcons.vector(AetherIcon.Reply),
            contentDescription = null,
            tint = ink.copy(alpha = 0.74f),
            modifier = Modifier.align(Alignment.CenterVertically).padding(end = 10.dp).size(20.dp),
        )
    }
}

private const val QUOTE_TEXT_ALPHA = 0.86f

@Composable
private fun BubbleTextWithMeta(model: MessageBubbleUiModel) {
    val colors = AetherTheme.colors
    val textColor = if (model.isOutgoing) colors.onOutgoingBubble else colors.onIncomingBubble
    val metaColor = (if (model.isOutgoing) colors.onOutgoingBubble else colors.onIncomingBubble).copy(alpha = 0.74f)
    val layoutHolder = remember { arrayOfNulls<TextLayoutResult>(1) }
    val baseStyle = AetherTheme.typography.body
    val scale = AetherTheme.chatTextScale
    val bodyStyle = remember(baseStyle, scale) {
        if (scale == 1f) baseStyle else baseStyle.copy(fontSize = baseStyle.fontSize * scale, lineHeight = baseStyle.lineHeight * scale)
    }
    InlineMetaLayout(
        lastLayout = { layoutHolder[0] },
        modifier = if (model.text.isEmpty()) {
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 7.dp)
        } else {
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        },
        text = {
            Text(
                text = model.text,
                style = if (model.text.isEmpty()) bodyStyle.copy(fontSize = 1.sp, lineHeight = 1.sp) else bodyStyle,
                color = textColor,
                onTextLayout = { layoutHolder[0] = it },
            )
        },
        meta = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                if (model.edited && model.editedLabel != null) {
                    Text(model.editedLabel, style = AetherTheme.typography.timestamp, color = metaColor)
                }
                Text(
                    model.timestamp,
                    style = AetherTheme.typography.timestamp.copy(fontSize = 10.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
                    color = metaColor,
                )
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

private val META_GAP = 12.dp
