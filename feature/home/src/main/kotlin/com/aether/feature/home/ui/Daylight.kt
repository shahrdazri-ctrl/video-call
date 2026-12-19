package com.aether.feature.home.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aether.core.designsystem.haptics.HapticEvent
import com.aether.core.designsystem.haptics.rememberAetherHaptics
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.theme.GardenScene
import com.aether.core.designsystem.theme.porcelain
import com.aether.core.designsystem.theme.prefs.ThemeMode
import com.aether.core.designsystem.theme.prefs.ThemePreferencesRepository
import com.aether.core.designsystem.theme.touchLight
import com.aether.feature.home.R
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.math.hypot
import kotlinx.coroutines.launch

@HiltViewModel
class DaylightViewModel @Inject constructor(private val preferences: ThemePreferencesRepository) : ViewModel() {
    fun setDark(dark: Boolean) {
        viewModelScope.launch { preferences.setMode(if (dark) ThemeMode.Dark else ThemeMode.Light) }
    }
}

/** A moving circular edge reveals the other garden. Only the visible image is kept composed at rest. */
@Composable
internal fun GardenPanorama(collapse: Float) {
    val dark = AetherTheme.colors.isDark
    val instant = AetherTheme.motion.reducedMotion || AetherTheme.wallpaper.lowPower
    val night by animateFloatAsState(
        if (dark) 1f else 0f,
        animationSpec = if (instant) snap() else tween(680),
        label = "daylight",
    )
    val alignment = BiasAlignment(0f, -0.13f)
    if (night < 1f) {
        GardenScene(Modifier.fillMaxSize(), night = false, alignment = alignment, alpha = 1f - collapse)
    }
    if (night > 0f) {
        val reveal = if (night == 1f) {
            Modifier
        } else {
            Modifier.drawWithContent {
                val radius = night * hypot(size.width, size.height)
                val path = Path().apply { addOval(Rect(Offset(size.width * 0.32f, size.height * 0.2f), radius)) }
                clipPath(path) { this@drawWithContent.drawContent() }
            }
        }
        GardenScene(Modifier.fillMaxSize().then(reveal), night = true, alignment = alignment, alpha = 1f - collapse)
    }
}

@Composable
internal fun DaylightButton(onSetDark: (Boolean) -> Unit) {
    val dark = AetherTheme.colors.isDark
    val haptics = rememberAetherHaptics()
    val description = stringResource(if (dark) R.string.home_day_mode else R.string.home_night_mode)
    val surface = AetherTheme.colors.canvas
    IconButton(
        modifier = Modifier.touchLight().testTag("garden-light").semantics { contentDescription = description }.padding(3.dp).porcelain(),
        onClick = {
            haptics.perform(HapticEvent.ReactionPop)
            onSetDark(!dark)
        },
    ) {
        Canvas(Modifier.size(25.dp)) {
            val r = size.minDimension / 2
            val gold = Brush.linearGradient(listOf(Color(0xFFFFF2C6), Color(0xFFFCC260), Color(0xFFD57621)))
            if (dark) {
                repeat(8) { i ->
                    rotate(i * 45f) {
                        drawLine(gold, Offset(r, r * 0.07f), Offset(r, r * 0.26f), 1.8.dp.toPx(), StrokeCap.Round)
                    }
                }
                drawCircle(gold, radius = r * 0.53f)
            } else {
                val blue = Brush.linearGradient(listOf(Color(0xFF37898F), Color(0xFF12334A)))
                drawCircle(blue, radius = r * 0.84f)
                drawCircle(surface, radius = r * 0.72f, center = Offset(r * 1.34f, r * 0.67f))
                drawCircle(gold, radius = r * 0.16f, center = Offset(r * 1.46f, r * 0.50f))
            }
        }
    }
}
