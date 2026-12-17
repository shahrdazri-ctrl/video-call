package com.aether.feature.settings.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.bubble.AetherMessageBubble
import com.aether.core.designsystem.bubble.ClusterPosition
import com.aether.core.designsystem.bubble.MessageBubbleUiModel
import com.aether.core.designsystem.icon.MessageTickStatus
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.wallpaper.AetherChatWallpaper
import com.aether.feature.settings.R

/**
 * Miniature conversation rendered with the *ambient* Aether theme: wallpaper, incoming and outgoing bubbles. Wrap it
 * in an `AetherTheme(preferences = …)` to preview unsaved settings. Announced as one summary to screen readers.
 */
@Composable
fun ChatPreviewPane(label: String, modifier: Modifier = Modifier) {
    val incoming = stringResource(R.string.settings_preview_incoming)
    val outgoingFirst = stringResource(R.string.settings_preview_outgoing_first)
    val outgoingSecond = stringResource(R.string.settings_preview_outgoing_second)
    val time = stringResource(R.string.settings_preview_time)
    val description = stringResource(R.string.settings_preview_description, label)
    val bubbles = remember(incoming, outgoingFirst, outgoingSecond, time) {
        listOf(
            MessageBubbleUiModel("in", incoming, isOutgoing = false, timestamp = time, position = ClusterPosition.Single),
            MessageBubbleUiModel("out1", outgoingFirst, true, time, ClusterPosition.Top, MessageTickStatus.Read),
            MessageBubbleUiModel("out2", outgoingSecond, true, time, ClusterPosition.Bottom, MessageTickStatus.Read),
        )
    }
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier
            .height(PreviewHeight)
            .clip(shape)
            .background(AetherTheme.colors.canvas)
            .border(1.dp, AetherTheme.colors.hairline, shape)
            .clearAndSetSemantics { contentDescription = description },
    ) {
        AetherChatWallpaper(Modifier.fillMaxSize())
        Column(Modifier.fillMaxWidth().padding(10.dp)) {
            Text(label, style = AetherTheme.typography.labelSmall, color = AetherTheme.colors.inkSecondary)
            bubbles.forEach { AetherMessageBubble(it) }
        }
    }
}

private val PreviewHeight = 240.dp
