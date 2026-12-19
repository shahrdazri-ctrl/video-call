package com.aether.core.designsystem.wallpaper

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.R
import com.aether.core.designsystem.theme.AetherPalette
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.theme.prefs.WallpaperSettings

private val MaxWallpaperBlur = 40.dp

/**
 * Chat background with the user's blur (RenderEffect, API 31+) and dim settings from
 * [AetherTheme.wallpaper]. Low-power mode pins it to the cached static snapshot.
 */
@Composable
fun AetherChatWallpaper(modifier: Modifier = Modifier, settings: WallpaperSettings = AetherTheme.wallpaper) {
    Box(modifier.fillMaxSize()) {
        val blur = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && settings.blur > 0f) {
            Modifier.blur(MaxWallpaperBlur * settings.blur)
        } else {
            Modifier
        }
        val colors = AetherTheme.colors
        if (settings.meshColors == null && colors.palette != AetherPalette.AmoledPitch) {
            val veil = if (colors.isDark) 0.13f else 0.12f
            Image(
                painterResource(if (colors.isDark) R.drawable.silk_night else R.drawable.silk_day),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().then(blur),
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to colors.canvas.copy(alpha = 0.12f),
                        0.32f to colors.canvas.copy(alpha = veil),
                        0.72f to colors.canvas.copy(alpha = veil),
                        1f to colors.canvas.copy(alpha = 0.36f),
                    ),
                ),
            )
        } else {
            AetherMeshGradient(
                modifier = Modifier.fillMaxSize().then(blur),
                colors = settings.meshColors ?: colors.meshColors,
                lowPower = settings.lowPower,
            )
        }
        if (settings.dim > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = settings.dim)))
    }
}
