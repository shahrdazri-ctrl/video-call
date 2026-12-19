package com.aether.core.designsystem.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Follow the actual touch without consuming it. All animation reads are in the layer or draw phase. */
@Composable
fun Modifier.touchLight(shape: Shape = CircleShape, depth: Float = 0.095f): Modifier {
    val reduced = AetherTheme.motion.reducedMotion
    val scope = rememberCoroutineScope()
    val pressure = remember { Animatable(0f) }
    var focus by remember { mutableStateOf(Offset.Zero) }
    return pointerInput(reduced) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            focus = down.position
            scope.launch { pressure.animateTo(1f, tween(if (reduced) 0 else 64)) }
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val point = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!point.pressed || (point.position - down.position).getDistance() > viewConfiguration.touchSlop * 2) break
                    focus = point.position
                } while (true)
            } finally {
                scope.launch {
                    if (reduced) {
                        pressure.snapTo(0f)
                    } else {
                        pressure.animateTo(0f, spring(dampingRatio = 0.53f, stiffness = 540f))
                    }
                }
            }
        }
    }.graphicsLayer {
        val p = if (reduced) 0f else pressure.value
        scaleX = 1f - p * depth
        scaleY = 1f - p * (depth + 0.018f)
        translationY = p * 1.6.dp.toPx()
        rotationY = if (p == 0f) 0f else (focus.x / size.width.coerceAtLeast(1f) - 0.5f) * p * depth * 90f
        cameraDistance = 22f * density
    }.drawWithContent {
        drawContent()
        val p = pressure.value
        if (p > 0f) {
            val light = Brush.radialGradient(
                listOf(Color.White.copy(alpha = p * 0.32f), Color.Transparent),
                center = focus,
                radius = 90.dp.toPx(),
            )
            drawOutline(shape.createOutline(size, layoutDirection, this), light)
        }
    }
}

/** A fine warm metal rim around a translucent ceramic or teal surface. */
@Composable
fun Modifier.cabochon(shape: Shape, accent: Boolean = false, raised: Boolean = true, retain: Boolean = false): Modifier {
    val colors = AetherTheme.colors
    val dark = colors.isDark
    val rim = if (dark) Color(0xFFFAD7A1) else Color(0xFFBB7B35)
    val surface = when {
        accent && dark -> listOf(Color(0xFF8AFFE4), Color(0xFF3EDAC6), Color(0xFF12ACAC))
        accent -> listOf(Color(0xFF159C93), Color(0xFF007875), Color(0xFF004953))
        dark -> listOf(Color(0xF3365160), Color(0xF0193343), Color(0xF0102433))
        else -> listOf(Color(0xFFFFFEFA), Color(0xF5FFF9F0), Color(0xF5F0E9DE))
    }
    return then(if (raised) Modifier.shadow(7.dp, shape, clip = false) else Modifier).graphicsLayer {
        this.shape = shape
        clip = true
        // The header and input stay fixed above a moving timeline. Retain their interior,
        // including icons and text, without clipping the outer shadow or press highlight.
        if (retain && size.width * size.height <= 400_000f) compositingStrategy = CompositingStrategy.Offscreen
    }.drawWithCache {
        val glaze = Brush.verticalGradient(surface)
        val outline = shape.createOutline(size, layoutDirection, this)
        val edge = Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.85f), rim.copy(alpha = 0.75f), Color.Transparent, rim, Color.White),
        )
        val edgeStroke = Stroke(1.55.dp.toPx())
        val shine = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.27f), Color.Transparent), endY = 7.dp.toPx())
        onDrawBehind {
            drawRect(glaze)
            drawRect(shine)
            drawOutline(outline, edge, style = edgeStroke)
        }
    }
}
