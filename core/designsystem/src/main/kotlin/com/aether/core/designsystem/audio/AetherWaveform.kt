package com.aether.core.designsystem.audio

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.R
import com.aether.core.designsystem.icon.AetherIcon
import com.aether.core.designsystem.icon.AetherIconSize
import com.aether.core.designsystem.icon.AetherIcons
import com.aether.core.designsystem.theme.AetherTheme
import kotlinx.collections.immutable.ImmutableList

private val BarWidth = 3.dp
private val BarGap = 2.dp
private val TrackHeight = 32.dp

/**
 * Voice-note player: play/pause, a Canvas waveform with animated progress fill and drag/tap-to-seek, a tabular
 * duration label and a 1×/1.5×/2× speed pill. Colors adapt to outgoing/incoming bubbles.
 */
@Composable
fun AetherAudioScrubber(
    samples: ImmutableList<Float>,
    progress: Float,
    isPlaying: Boolean,
    speed: PlaybackSpeed,
    durationLabel: String,
    onPlayPause: () -> Unit,
    onSeek: (Float) -> Unit,
    onSpeedChange: (PlaybackSpeed) -> Unit,
    modifier: Modifier = Modifier,
    isOutgoing: Boolean = false,
) {
    val colors = AetherTheme.colors
    val ink = if (isOutgoing) colors.onOutgoingBubble else colors.onIncomingBubble
    val secondary = if (isOutgoing) colors.onOutgoingBubbleSecondary else colors.onIncomingBubbleSecondary
    val active = if (isOutgoing) colors.onOutgoingBubble else colors.accent
    Row(
        modifier = modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val playLabel = stringResource(if (isPlaying) R.string.aether_audio_pause else R.string.aether_audio_play)
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(active.copy(alpha = PLAY_BUTTON_ALPHA), CircleShape)
                .clickable(onClick = onPlayPause)
                .semantics { contentDescription = playLabel },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AetherIcons.vector(if (isPlaying) AetherIcon.Pause else AetherIcon.Play, AetherIconSize.Compact),
                contentDescription = null,
                tint = ink,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            WaveformTrack(
                samples = samples,
                progress = progress,
                activeColor = active,
                inactiveColor = secondary.copy(alpha = INACTIVE_ALPHA),
                onSeek = onSeek,
            )
            Text(durationLabel, style = AetherTheme.typography.timestamp, color = secondary)
        }
        PlaybackSpeedPill(speed = speed, color = ink, onClick = { onSpeedChange(speed.next()) })
    }
}

private const val PLAY_BUTTON_ALPHA = 0.18f
private const val INACTIVE_ALPHA = 0.45f

@Composable
private fun WaveformTrack(
    samples: ImmutableList<Float>,
    progress: Float,
    activeColor: Color,
    inactiveColor: Color,
    onSeek: (Float) -> Unit,
) {
    val motion = AetherTheme.motion
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var scrub by remember { mutableStateOf<Float?>(null) }
    val animated = animateFloatAsState(progress.coerceIn(0f, 1f), motion.swipeSnap(), label = "waveProgress")
    val currentOnSeek by rememberUpdatedState(onSeek)
    val description = stringResource(R.string.aether_audio_scrubber)
    Spacer(
        modifier = Modifier
            .fillMaxWidth()
            .height(TrackHeight)
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(progress.coerceIn(0f, 1f), 0f..1f)
                setProgress { target ->
                    currentOnSeek(target.coerceIn(0f, 1f))
                    true
                }
            }
            .pointerInput(rtl) {
                detectTapGestures { offset -> currentOnSeek(WaveformMath.fractionAt(offset.x, size.width.toFloat(), rtl)) }
            }
            .pointerInput(rtl) {
                detectHorizontalDragGestures(
                    onDragStart = { scrub = WaveformMath.fractionAt(it.x, size.width.toFloat(), rtl) },
                    onDragEnd = {
                        scrub?.let(currentOnSeek)
                        scrub = null
                    },
                    onDragCancel = { scrub = null },
                ) { change, _ ->
                    change.consume()
                    scrub = WaveformMath.fractionAt(change.position.x, size.width.toFloat(), rtl)
                }
            }
            .drawWithCache {
                // Bars are resampled once per size/sample set; progress frames only re-run the draw block.
                val barWidth = BarWidth.toPx()
                val gap = BarGap.toPx()
                val bars = WaveformMath.resample(samples, WaveformMath.barCount(size.width, barWidth, gap))
                onDrawBehind {
                    val shown = scrub ?: animated.value
                    drawBars(bars, barWidth, gap, rtl) { index ->
                        if ((index + 0.5f) / bars.size <= shown) activeColor else inactiveColor
                    }
                }
            },
    )
}

private inline fun DrawScope.drawBars(bars: FloatArray, barWidth: Float, gap: Float, rtl: Boolean, color: (Int) -> Color) {
    val radius = CornerRadius(barWidth / 2, barWidth / 2)
    bars.forEachIndexed { index, amplitude ->
        val height = (size.height * amplitude).coerceAtLeast(barWidth)
        val slot = if (rtl) bars.size - 1 - index else index
        val left = slot * (barWidth + gap)
        drawRoundRect(
            color = color(index),
            topLeft = Offset(left, (size.height - height) / 2),
            size = Size(barWidth, height),
            cornerRadius = radius,
        )
    }
}

/** 1× / 1.5× / 2× toggle in the monospace telemetry face. */
@Composable
fun PlaybackSpeedPill(speed: PlaybackSpeed, color: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val motion = AetherTheme.motion
    val persian = LocalConfiguration.current.locales[0].language == "fa"
    fun label(rate: PlaybackSpeed): String = if (!persian) rate.label else when (rate) {
        PlaybackSpeed.Normal -> "۱×"
        PlaybackSpeed.Fast -> "۱٫۵×"
        PlaybackSpeed.Double -> "۲×"
    }
    val description = stringResource(R.string.aether_audio_speed, label(speed))
    Box(
        modifier = modifier
            .widthIn(min = 44.dp)
            .background(color.copy(alpha = SPEED_PILL_ALPHA), CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = speed,
            transitionSpec = { (scaleIn(motion.bubblePop()) + fadeIn(motion.fade())) togetherWith fadeOut(motion.fade()) },
            label = "speed",
        ) { value ->
            // Rates such as "1.5×" are numeric notation and must not be bidi-mirrored in RTL locales.
            val type = if (persian) AetherTheme.typography.labelSmall else AetherTheme.typography.telemetry
            Text(label(value), style = type.copy(textDirection = TextDirection.Ltr), color = color)
        }
    }
}

private const val SPEED_PILL_ALPHA = 0.16f

/**
 * Live microphone meter for recording: the most recent amplitudes scroll in from the end edge, the newest bar in
 * the accent color.
 */
@Composable
fun AetherVoiceRecorderWaveform(
    amplitudes: ImmutableList<Float>,
    modifier: Modifier = Modifier,
    color: Color = AetherTheme.colors.ink,
    liveColor: Color = AetherTheme.colors.error,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val description = stringResource(R.string.aether_audio_recording)
    val history = color.copy(alpha = LIVE_HISTORY_ALPHA)
    Spacer(
        modifier
            .fillMaxWidth()
            .height(TrackHeight)
            .semantics { contentDescription = description }
            .drawWithCache {
                val barWidth = BarWidth.toPx()
                val gap = BarGap.toPx()
                val bars = WaveformMath.liveWindow(amplitudes, WaveformMath.barCount(size.width, barWidth, gap))
                onDrawBehind { drawBars(bars, barWidth, gap, rtl) { index -> if (index == bars.lastIndex) liveColor else history } }
            },
    )
}

private const val LIVE_HISTORY_ALPHA = 0.72f
