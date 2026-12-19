package com.aether.core.designsystem.avatar

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.aether.core.designsystem.theme.AetherTheme
import kotlinx.collections.immutable.ImmutableList

/** Story halo state around an avatar. */
enum class StoryRingState { None, Unseen, Seen, CloseFriends }

@Immutable
data class AvatarUiModel(
    /** Stable identity used for the monogram gradient (never the editable display name). */
    val id: String,
    val displayName: String,
    val imageUrl: String? = null,
    val isOnline: Boolean = false,
    val story: StoryRingState = StoryRingState.None,
)

private const val RING_ROTATION_MILLIS = 6000
private const val PULSE_MILLIS = 1600
private const val PRESENCE_FRACTION = 0.27f
private const val MONOGRAM_TEXT_FRACTION = 0.38f

/**
 * Avatar: Coil 3 image over a deterministic monogram gradient (shown while loading, on error, or without a photo),
 * an animated story halo (unseen gradient sweep, quiet seen ring, emerald close-friends ring) and a pulsing
 * online dot.
 */
@Composable
fun AetherAvatar(
    model: AvatarUiModel,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    contentDescription: String? = model.displayName,
) {
    val colors = AetherTheme.colors
    val ringWidth = (size * 0.05f).coerceIn(2.dp, 3.dp)
    val ringGap = (size * 0.04f).coerceIn(1.5.dp, 3.dp)
    val inset = if (model.story == StoryRingState.None) 0.dp else ringWidth + ringGap
    Box(
        modifier = modifier
            .size(size)
            .semantics { if (contentDescription != null) this.contentDescription = contentDescription },
    ) {
        if (model.story != StoryRingState.None) StoryRing(model.story, ringWidth)
        AvatarImage(model, Modifier.fillMaxSize().padding(inset).clip(CircleShape))
        if (model.isOnline) PresenceDot(size, colors.online, colors.canvas)
    }
}

/** Monogram + network image filling the given (already clipped) bounds. */
@Composable
fun AvatarImage(model: AvatarUiModel, modifier: Modifier = Modifier) {
    val gradient = remember(model.id) { Monogram.gradientFor(model.id) }
    val initials = remember(model.displayName) { Monogram.initials(model.displayName) }
    Box(
        modifier.drawWithCache {
            val base = Brush.radialGradient(
                listOf(gradient.start, gradient.end, Color.Black.copy(alpha = 0.32f)),
                center = Offset(size.width * 0.32f, size.height * 0.18f),
                radius = size.maxDimension.coerceAtLeast(1f),
            )
            val sheen = Brush.verticalGradient(
                listOf(Color.White.copy(alpha = 0.24f), Color.Transparent, Color.Transparent),
            )
            val w = size.width
            val h = size.height
            val variant = Math.floorMod(Monogram.stableHash(model.id), 7)
            val horizon = h * (0.65f + variant * 0.015f)
            val distant = Path().apply {
                moveTo(0f, horizon)
                lineTo(0.21f * w, 0.55f * h)
                lineTo(0.53f * w, 0.79f * h)
                lineTo(0.82f * w, horizon - 0.16f * h)
                lineTo(w, horizon)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            val hill = Path().apply {
                moveTo(0f, horizon - 0.05f * h)
                cubicTo(0.25f * w, horizon, 0.36f * w, h, w, 0.62f * h)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            val rim = Stroke(0.8.dp.toPx())
            onDrawBehind {
                drawRect(gradient.end)
                drawRect(base)
                drawPath(distant, Color.White.copy(alpha = 0.12f))
                drawPath(hill, Color.Black.copy(alpha = 0.16f))
                drawCircle(Color(0xCCFFE1AB), w * 0.046f, Offset(w * (0.27f + variant * 0.07f), h * 0.20f))
                drawCircle(sheen, radius = size.minDimension * 0.48f)
                drawCircle(Color.White.copy(alpha = 0.26f), radius = size.minDimension * 0.48f, style = rim)
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        MonogramText(initials)
        if (model.imageUrl != null) {
            AsyncImage(
                model = ImageRequest.Builder(LocalPlatformContext.current)
                    .data(model.imageUrl)
                    .crossfade(!model.imageUrl.startsWith("/") && !AetherTheme.motion.reducedMotion)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Glyphs are sized from the actual tile (not the font scale) so collage quarters and headers stay balanced. */
@Composable
private fun BoxScope.MonogramText(initials: String) {
    BoxWithConstraints(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
        val fontSize = with(LocalDensity.current) { (minOf(maxWidth, maxHeight) * MONOGRAM_TEXT_FRACTION).toSp() }
        Text(
            text = initials,
            color = Color.White,
            fontSize = fontSize,
            fontWeight = FontWeight.SemiBold,
            style = AetherTheme.typography.title,
            maxLines = 1,
        )
    }
}

@Composable
private fun BoxScope.StoryRing(state: StoryRingState, width: Dp) {
    val colors = AetherTheme.colors
    val rotation = ringRotation(animate = state == StoryRingState.Unseen && AetherTheme.motion.ambientAnimationsEnabled)
    val brush = when (state) {
        StoryRingState.Unseen -> Brush.sweepGradient(colors.storyRingColors)
        StoryRingState.CloseFriends -> Brush.sweepGradient(
            listOf(colors.closeFriends, colors.closeFriends.copy(alpha = CLOSE_FRIENDS_SHEEN), colors.closeFriends),
        )
        else -> Brush.linearGradient(listOf(colors.storySeen, colors.storySeen))
    }
    val strokeWidth = if (state == StoryRingState.Seen) width * 0.6f else width
    Canvas(Modifier.matchParentSize()) {
        val stroke = strokeWidth.toPx()
        rotate(rotation.value) {
            drawCircle(brush = brush, radius = (size.minDimension - stroke) / 2, style = Stroke(stroke))
        }
    }
}

@Composable
private fun ringRotation(animate: Boolean): State<Float> {
    if (!animate) return remember { mutableFloatStateOf(0f) }
    return rememberInfiniteTransition(label = "storyRing").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(RING_ROTATION_MILLIS, easing = LinearEasing)),
        label = "storyRingRotation",
    )
}

@Composable
private fun BoxScope.PresenceDot(avatarSize: Dp, color: Color, border: Color) {
    val dot = avatarSize * PRESENCE_FRACTION
    val pulseEnabled = AetherTheme.motion.ambientAnimationsEnabled
    val pulse = if (pulseEnabled) {
        rememberInfiniteTransition(label = "presence").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(PULSE_MILLIS, easing = LinearEasing), RepeatMode.Restart),
            label = "presencePulse",
        )
    } else {
        remember { mutableFloatStateOf(1f) }
    }
    Box(
        Modifier
            .align(Alignment.BottomEnd)
            .offset(x = dot * 0.05f, y = dot * 0.05f)
            .size(dot)
            .drawBehind {
                val p = pulse.value
                if (pulseEnabled) {
                    drawCircle(color.copy(alpha = (1f - p) * PULSE_MAX_ALPHA), radius = size.minDimension / 2 * (1f + p * PULSE_GROWTH))
                }
            }
            .background(border, CircleShape)
            .padding(dot * 0.16f)
            .background(color, CircleShape),
    )
}

private const val PULSE_MAX_ALPHA = 0.45f
private const val CLOSE_FRIENDS_SHEEN = 0.7f
private const val PULSE_GROWTH = 0.9f

/** Fractional tile rectangles for a group collage. */
@Immutable
data class CollageTile(val x: Float, val y: Float, val width: Float, val height: Float)

object GroupCollage {
    const val MAX_TILES = 4

    /** 1 → full, 2 → halves, 3 → half + two quarters, 4+ → quarters (start side first; mirrored in RTL). */
    fun tiles(count: Int): List<CollageTile> = when (count.coerceIn(0, MAX_TILES)) {
        0 -> emptyList()
        1 -> listOf(CollageTile(0f, 0f, 1f, 1f))
        2 -> listOf(CollageTile(0f, 0f, 0.5f, 1f), CollageTile(0.5f, 0f, 0.5f, 1f))
        3 -> listOf(CollageTile(0f, 0f, 0.5f, 1f), CollageTile(0.5f, 0f, 0.5f, 0.5f), CollageTile(0.5f, 0.5f, 0.5f, 0.5f))
        else -> listOf(
            CollageTile(0f, 0f, 0.5f, 0.5f),
            CollageTile(0.5f, 0f, 0.5f, 0.5f),
            CollageTile(0f, 0.5f, 0.5f, 0.5f),
            CollageTile(0.5f, 0.5f, 0.5f, 0.5f),
        )
    }
}

/** 2×2 collage of member avatars for groups without a photo, separated by canvas-colored hairlines. */
@Composable
fun AetherGroupAvatar(
    members: ImmutableList<AvatarUiModel>,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    contentDescription: String? = null,
) {
    val separator = 1.dp
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(AetherTheme.colors.canvas)
            .semantics { if (contentDescription != null) this.contentDescription = contentDescription },
    ) {
        GroupCollage.tiles(members.size).forEachIndexed { index, tile ->
            AvatarImage(
                model = members[index],
                modifier = Modifier
                    .offset(
                        x = size * tile.x + if (tile.x > 0f) separator / 2 else 0.dp,
                        y = size * tile.y + if (tile.y > 0f) separator / 2 else 0.dp,
                    )
                    .size(
                        width = size * tile.width - if (tile.width < 1f) separator / 2 else 0.dp,
                        height = size * tile.height - if (tile.height < 1f) separator / 2 else 0.dp,
                    ),
            )
        }
    }
}
