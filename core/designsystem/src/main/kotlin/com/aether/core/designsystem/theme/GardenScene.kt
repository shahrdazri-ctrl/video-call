package com.aether.core.designsystem.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.R

/** Two local, bounded-size illustrations. Draw a crop in-place without allocating a bitmap per frame. */
@Composable
fun GardenScene(
    modifier: Modifier = Modifier,
    night: Boolean = AetherTheme.colors.isDark,
    alignment: Alignment = Alignment.Center,
    alpha: Float = 1f,
) {
    Image(
        painter = painterResource(if (night) R.drawable.garden_night else R.drawable.garden_day),
        contentDescription = null,
        alpha = alpha,
        contentScale = ContentScale.Crop,
        alignment = alignment,
        modifier = modifier,
    )
}

/** Porcelain buttons edged with a narrow band of gold, legible over either illustration. */
@Composable
fun Modifier.porcelain(): Modifier {
    val colors = AetherTheme.colors
    val glint = if (colors.isDark) Color(0xFFEDC688) else Color(0xFFB48946)
    return shadow(6.dp, CircleShape)
        .background(Brush.verticalGradient(listOf(colors.surfaceElevated, colors.canvas)), CircleShape)
        .border(
            1.dp,
            Brush.linearGradient(listOf(Color.White.copy(alpha = 0.76f), glint, glint.copy(alpha = 0.22f))),
            CircleShape,
        )
}

/** A profile medallion interrupts the lower edge of the illustration. */
@Composable
fun GardenBanner(modifier: Modifier = Modifier, portrait: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth().height(164.dp)) {
        val frame = RoundedCornerShape(28.dp)
        GardenScene(
            modifier = Modifier.fillMaxWidth().height(126.dp).clip(frame)
                .border(1.dp, Color(0xA2E9C47E), frame),
        )
        Box(
            Modifier.align(Alignment.BottomCenter).size(88.dp).porcelain(),
            contentAlignment = Alignment.Center,
        ) {
            portrait()
        }
    }
}
