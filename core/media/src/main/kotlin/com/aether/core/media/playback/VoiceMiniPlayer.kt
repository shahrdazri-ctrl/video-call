package com.aether.core.media.playback

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.core.designsystem.audio.PlaybackSpeed
import com.aether.core.designsystem.audio.PlaybackSpeedPill
import com.aether.core.designsystem.glass.AetherGlassSurface
import com.aether.core.designsystem.icon.AetherIcon
import com.aether.core.designsystem.icon.AetherIconSize
import com.aether.core.designsystem.icon.AetherIcons
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.media.R
import com.aether.core.media.voice.formatVoiceDuration

/** Glass mini-player pinned under the top bar while any voice note plays; survives navigation between chats. */
@Composable
fun VoiceMiniPlayer(controller: VoicePlaybackController, modifier: Modifier = Modifier) {
    val state by controller.state.collectAsStateWithLifecycle()
    VoiceMiniPlayer(
        state = state,
        onPlayPause = controller::togglePlayPause,
        onNext = controller::skipNext,
        onSpeedChange = controller::setSpeed,
        onClose = controller::stop,
        modifier = modifier,
    )
}

/** Stateless mini-player. */
@Composable
fun VoiceMiniPlayer(
    state: VoicePlaybackState,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onSpeedChange: (PlaybackSpeed) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = state.isActive,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = modifier,
    ) {
        val track = state.current ?: return@AnimatedVisibility
        val colors = AetherTheme.colors
        AetherGlassSurface(Modifier.fillMaxWidth().padding(horizontal = 8.dp), shape = RoundedCornerShape(20.dp)) {
            Column {
                Row(
                    Modifier.padding(horizontal = 8.dp, vertical = 6.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PlayerButton(
                        if (state.isPlaying) AetherIcon.Pause else AetherIcon.Play,
                        stringResource(if (state.isPlaying) R.string.media_player_pause else R.string.media_player_play),
                        onPlayPause,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            track.senderLabel,
                            style = AetherTheme.typography.titleSmall,
                            color = colors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val meta = buildString {
                            append(formatVoiceDuration(state.positionMs))
                            append(" / ")
                            append(formatVoiceDuration(state.durationMs))
                            if (state.queue.tracks.size > 1) {
                                append(" · ")
                            }
                        }
                        val queueLabel = if (state.queue.tracks.size > 1) {
                            stringResource(R.string.media_player_queue, state.queue.index + 1, state.queue.tracks.size)
                        } else {
                            ""
                        }
                        Text(meta + queueLabel, style = AetherTheme.typography.label, color = colors.inkSecondary, maxLines = 1)
                    }
                    if (state.route == AudioRoute.EARPIECE) {
                        val earpiece = stringResource(R.string.media_player_earpiece)
                        Icon(
                            AetherIcons.vector(AetherIcon.Speaker, AetherIconSize.Compact),
                            contentDescription = earpiece,
                            tint = colors.accent,
                        )
                    }
                    PlaybackSpeedPill(speed = state.speed, color = colors.ink, onClick = { onSpeedChange(state.speed.next()) })
                    if (state.queue.hasNext) PlayerButton(AetherIcon.Forward, stringResource(R.string.media_player_next), onNext)
                    PlayerButton(AetherIcon.Close, stringResource(R.string.media_player_close), onClose)
                }
                val accent = colors.accent
                val track2 = colors.inkSecondary.copy(alpha = TRACK_ALPHA)
                Canvas(Modifier.fillMaxWidth().height(2.dp)) {
                    val y = size.height / 2
                    drawLine(track2, Offset(0f, y), Offset(size.width, y), strokeWidth = size.height)
                    drawLine(accent, Offset(0f, y), Offset(size.width * state.progress, y), size.height, StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
private fun PlayerButton(icon: AetherIcon, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(AetherIcons.vector(icon, AetherIconSize.Compact), contentDescription = null, tint = AetherTheme.colors.ink)
    }
}

private const val TRACK_ALPHA = 0.25f
