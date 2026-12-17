package com.aether.core.designsystem.status

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.R
import com.aether.core.designsystem.glass.AetherGlassSurface
import com.aether.core.designsystem.icon.AetherIcon
import com.aether.core.designsystem.icon.AetherIconSize
import com.aether.core.designsystem.icon.AetherIcons
import com.aether.core.designsystem.theme.AetherColorScheme
import com.aether.core.designsystem.theme.AetherTheme

/**
 * Connectivity states the pill can show. Deliberately UI-only: the network layer maps its own quality model onto
 * this enum, keeping `:core:designsystem` free of network dependencies.
 */
enum class NetworkPillStatus(@StringRes val labelRes: Int, val icon: AetherIcon?, val pulsing: Boolean) {
    /** Healthy link: the pill collapses away. */
    Healthy(0, null, pulsing = false),
    Offline(R.string.aether_net_offline, AetherIcon.Offline, pulsing = false),
    SurvivalMode2G(R.string.aether_net_survival, AetherIcon.Network2G, pulsing = false),
    Connecting(R.string.aether_net_connecting, null, pulsing = true),
    Reconnecting(R.string.aether_net_reconnecting, null, pulsing = true),
    ;

    val isVisible: Boolean get() = this != Healthy
}

@Immutable
data class NetworkPillUiState(val status: NetworkPillStatus, val queuedCount: Int = 0)

/** Semantic tone of each status. */
fun NetworkPillStatus.toneColor(colors: AetherColorScheme): Color = when (this) {
    NetworkPillStatus.Healthy, NetworkPillStatus.Connecting -> colors.accent
    NetworkPillStatus.Offline -> colors.error
    NetworkPillStatus.SurvivalMode2G, NetworkPillStatus.Reconnecting -> colors.alert
}

/**
 * Floating telemetry pill pinned to the top of the screen. Springs down when the link degrades, crossfades and
 * resizes between states, and collapses when the connection is healthy. Announced politely to TalkBack.
 */
@Composable
fun AetherNetworkStatusPill(state: NetworkPillUiState, modifier: Modifier = Modifier) {
    val motion = AetherTheme.motion
    AnimatedVisibility(
        visible = state.status.isVisible,
        modifier = modifier,
        enter = slideInVertically(motion.sheetDetent()) { -it } + expandVertically(motion.sheetDetent()) + fadeIn(motion.fade()),
        exit = slideOutVertically(motion.sheetDetent()) { -it } + shrinkVertically(motion.sheetDetent()) + fadeOut(motion.fade()),
    ) {
        AetherGlassSurface(
            modifier = Modifier.padding(top = 8.dp),
            shape = CircleShape,
            shadowElevation = 6.dp,
            border = AetherTheme.colors.hairline,
        ) {
            AnimatedContent(
                targetState = state,
                transitionSpec = {
                    val resize = SizeTransform(clip = false) { _, _ -> motion.swipeSnap() }
                    fadeIn(motion.fade()) togetherWith fadeOut(motion.fade()) using resize
                },
                contentKey = { it.status to it.queuedCount },
                label = "networkPill",
            ) { shown ->
                // During exit the last visible state keeps rendering, so Healthy never needs a label.
                if (shown.status.isVisible) PillContent(shown)
            }
        }
    }
}

@Composable
private fun PillContent(state: NetworkPillUiState) {
    val colors = AetherTheme.colors
    val tone = state.status.toneColor(colors)
    val label = if (state.status == NetworkPillStatus.Offline && state.queuedCount > 0) {
        pluralStringResource(R.plurals.aether_net_offline_queued, state.queuedCount, state.queuedCount)
    } else {
        stringResource(state.status.labelRes)
    }
    Row(
        modifier = Modifier
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val icon = state.status.icon
        if (icon != null) {
            Icon(AetherIcons.vector(icon, AetherIconSize.Compact), contentDescription = null, tint = tone, modifier = Modifier.size(16.dp))
        } else {
            StatusDot(tone, pulsing = state.status.pulsing)
        }
        Text(label, style = AetherTheme.typography.telemetry, color = colors.ink, maxLines = 1)
    }
}

@Composable
private fun StatusDot(color: Color, pulsing: Boolean) {
    val motion = AetherTheme.motion
    val alpha = if (pulsing && motion.ambientAnimationsEnabled) {
        val transition = rememberInfiniteTransition(label = "statusDot")
        val value by transition.animateFloat(
            initialValue = 1f,
            targetValue = DOT_MIN_ALPHA,
            animationSpec = infiniteRepeatable(tween(DOT_PULSE_MILLIS), RepeatMode.Reverse),
            label = "statusDotAlpha",
        )
        value
    } else {
        remember { mutableFloatStateOf(1f) }.floatValue
    }
    Canvas(Modifier.size(8.dp)) { drawCircle(color.copy(alpha = alpha)) }
}

private const val DOT_MIN_ALPHA = 0.3f
private const val DOT_PULSE_MILLIS = 700
