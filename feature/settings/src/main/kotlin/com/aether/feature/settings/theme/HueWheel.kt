package com.aether.feature.settings.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.theme.AetherTheme
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Pure geometry of the hue wheel (0° at the top, clockwise), unit-tested. */
object HueMath {
    const val FULL_TURN = 360f

    /** Hue for a touch at offset ([dx], [dy]) from the wheel centre. */
    fun hueAt(dx: Float, dy: Float): Float {
        val degrees = Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble())).toFloat()
        return normalize(degrees)
    }

    fun normalize(hue: Float): Float = ((hue % FULL_TURN) + FULL_TURN) % FULL_TURN

    /** Offset of the thumb for [hue] on a ring of [radius]. */
    fun thumbOffset(hue: Float, radius: Float): Offset {
        val radians = hue / FULL_TURN * 2 * PI
        return Offset((radius * sin(radians)).toFloat(), (-radius * cos(radians)).toFloat())
    }

    /** Rounds to whole degrees and wraps 360 → 0, so TalkBack adjustments land on clean values. */
    fun snap(hue: Float): Float = normalize(hue.roundToInt().toFloat())
}

private val HueStops = List(7) { Color.hsv(it * 60f % HueMath.FULL_TURN, 0.75f, 0.95f) }

/**
 * Circular accent-hue picker. Tap or drag anywhere on the ring; TalkBack users adjust it like a slider
 * (`setProgress`) and hear the current hue as the state description.
 */
@Composable
fun HueWheel(
    hue: Float?,
    onHueChange: (Float) -> Unit,
    onHueChangeFinished: () -> Unit,
    label: String,
    valueDescription: String,
    modifier: Modifier = Modifier,
    diameter: Dp = 200.dp,
) {
    val latestChange by rememberUpdatedState(onHueChange)
    val latestFinish by rememberUpdatedState(onHueChangeFinished)
    val ring = 22.dp
    val thumbFill = hue?.let { Color.hsv(it, 0.75f, 0.95f) } ?: AetherTheme.colors.accent
    val thumbBorder = AetherTheme.colors.ink
    Box(
        modifier
            .size(diameter)
            .semantics {
                contentDescription = label
                stateDescription = valueDescription
                progressBarRangeInfo = ProgressBarRangeInfo(hue ?: 0f, 0f..HueMath.FULL_TURN)
                setProgress { target ->
                    latestChange(HueMath.snap(target))
                    latestFinish()
                    true
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    latestChange(HueMath.hueAt(pos.x - size.width / 2f, pos.y - size.height / 2f))
                    latestFinish()
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(onDragEnd = { latestFinish() }) { change, _ ->
                    latestChange(HueMath.hueAt(change.position.x - size.width / 2f, change.position.y - size.height / 2f))
                }
            },
    ) {
        Canvas(Modifier.size(diameter)) {
            val strokePx = ring.toPx()
            val radius = size.minDimension / 2f - strokePx / 2f
            // sweepGradient starts at 3 o'clock; rotate so 0° sits at 12 o'clock like the picker math.
            rotateQuarter {
                drawCircle(Brush.sweepGradient(HueStops, center), radius = radius, style = Stroke(strokePx))
            }
            if (hue != null) {
                val thumb = center + HueMath.thumbOffset(hue, radius)
                drawCircle(thumbBorder, radius = strokePx * 0.62f, center = thumb)
                drawCircle(thumbFill, radius = strokePx * 0.48f, center = thumb)
            }
            drawCircle(thumbFill, radius = radius * 0.42f, center = center)
        }
    }
}

private inline fun androidx.compose.ui.graphics.drawscope.DrawScope.rotateQuarter(
    block: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit,
) {
    drawContext.transform.rotate(-90f, center)
    block()
    drawContext.transform.rotate(90f, center)
}
