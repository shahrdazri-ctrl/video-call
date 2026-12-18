package com.aether.core.designsystem.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.R
import com.aether.core.designsystem.icon.AetherIcon
import com.aether.core.designsystem.icon.AetherIcons

/** Fine concentric engraving shared by the welcome illustration and voice calls. */
@Composable
fun Modifier.flightHalo(): Modifier {
    val colors = AetherTheme.colors
    return drawWithCache {
        val radius = size.minDimension / 2
        val aqua = colors.accent
        val rim = Stroke(0.8.dp.toPx())
        val light = Brush.radialGradient(
            listOf(aqua.copy(alpha = 0.24f), aqua.copy(alpha = 0.06f), Color.Transparent),
            radius = radius.coerceAtLeast(1f),
        )
        onDrawBehind {
            drawCircle(light, radius)
            drawCircle(aqua.copy(alpha = 0.22f), radius * 0.72f, style = rim)
            drawCircle(aqua.copy(alpha = 0.16f), radius * 0.91f, style = rim)
            repeat(72) { i ->
                rotate(i * 5f) {
                    val long = i % 9 == 0
                    val from = center - Offset(0f, radius * 0.86f)
                    drawLine(
                        aqua.copy(alpha = if (long) 0.65f else 0.22f),
                        from,
                        from + Offset(0f, radius * if (long) 0.055f else 0.016f),
                        rim.width,
                    )
                }
            }
        }
    }
}

@Composable
fun FlightMark(modifier: Modifier = Modifier, symbol: AetherIcon? = null) {
    val colors = AetherTheme.colors
    Box(modifier.flightHalo(), contentAlignment = Alignment.Center) {
        if (symbol == null) {
            Image(painterResource(R.drawable.swallow), contentDescription = null, modifier = Modifier.fillMaxSize(0.89f))
        } else {
            Box(Modifier.fillMaxSize(0.56f).enamel(CircleShape), contentAlignment = Alignment.Center) {
                Icon(AetherIcons.vector(symbol), contentDescription = null, Modifier.fillMaxSize(0.54f), tint = colors.onAccent)
            }
        }
    }
}

/** Raised accent with a narrow reflected edge and a tinted contact shadow. */
@Composable
fun Modifier.enamel(shape: Shape): Modifier {
    val colors = AetherTheme.colors
    val edge = if (colors.isDark) Color(0xFF2BBBAF) else Color(0xFF00525D)
    return shadow(10.dp, shape, ambientColor = colors.accent, spotColor = edge)
        .background(Brush.linearGradient(listOf(colors.accent, edge)), shape)
        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.5f), Color.Transparent)), shape)
}
