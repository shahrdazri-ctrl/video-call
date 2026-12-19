package com.aether.feature.chat.conversation.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.theme.cabochon
import com.aether.core.designsystem.theme.touchLight
import com.aether.feature.chat.R
import com.aether.feature.chat.model.ReactionPillUi
import kotlinx.collections.immutable.ImmutableList

/**
 * Reaction pills under a bubble (Phase 094). A pill pops in with the bubble spring; when the user's own reaction
 * lands, an accent ring "blooms" outward behind it. Tap toggles the reaction, long-press opens who-reacted.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReactionPills(
    reactions: ImmutableList<ReactionPillUi>,
    isOutgoing: Boolean,
    onToggle: (String) -> Unit,
    onShowReactors: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (reactions.isEmpty()) return
    FlowRow(
        modifier = modifier.offset(y = (-7).dp).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, if (isOutgoing) Alignment.End else Alignment.Start),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        reactions.forEach { pill -> ReactionPill(pill, onClick = { onToggle(pill.emoji) }, onLongClick = onShowReactors) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReactionPill(pill: ReactionPillUi, onClick: () -> Unit, onLongClick: () -> Unit) {
    val colors = AetherTheme.colors
    val motion = AetherTheme.motion
    val haptics = AetherTheme.haptics
    val scale = remember { Animatable(if (motion.reducedMotion) 1f else POP_FROM) }
    val bloom = remember { Animatable(if (pill.includesSelf) 1f else 0f) }
    LaunchedEffect(Unit) { scale.animateTo(1f, motion.bubblePop()) }
    LaunchedEffect(pill.count) {
        if (scale.value >= 1f && !motion.reducedMotion) {
            scale.snapTo(BUMP)
            scale.animateTo(1f, motion.bubblePop())
        }
    }
    LaunchedEffect(pill.includesSelf) {
        if (pill.includesSelf && bloom.value < 1f) {
            haptics.onReactionPop()
            bloom.snapTo(0f)
            bloom.animateTo(1f, motion.bubblePop())
        } else if (!pill.includesSelf) {
            bloom.snapTo(0f)
        }
    }
    val description = stringResource(R.string.chat_reaction_pill, pill.emoji, pill.count)
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
                alpha = if (pill.pending) PENDING_ALPHA else 1f
            }
            .drawBehind {
                val b = bloom.value
                if (b in 0.01f..0.99f) {
                    drawCircle(
                        color = colors.accent.copy(alpha = 1f - b),
                        radius = size.maxDimension * (0.5f + b * 0.6f),
                        center = Offset(size.width / 2, size.height / 2),
                        style = Stroke(width = 2.dp.toPx() * (1f - b) + 0.5f),
                    )
                }
            }
            .touchLight(shape, depth = 0.16f)
            .cabochon(shape, accent = pill.includesSelf)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .semantics { contentDescription = description }
            .testTag("reaction-${pill.emoji}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(pill.emoji, style = AetherTheme.typography.body)
        if (pill.count > 1) {
            Text(
                String.format(LocalConfiguration.current.locales[0], "%d", pill.count),
                style = AetherTheme.typography.labelSmall,
                color = if (pill.includesSelf) colors.onAccent else colors.inkSecondary,
            )
        }
    }
}

private const val POP_FROM = 0.4f
private const val BUMP = 1.18f
private const val PENDING_ALPHA = 0.6f
