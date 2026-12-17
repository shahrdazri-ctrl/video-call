package com.aether.core.designsystem.glass

import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max

/** How a glass surface is rendered on the current device. */
enum class GlassMode {
    /** Hardware `RenderEffect` backdrop blur (API 31+). */
    Blur,

    /** Opaque-leaning translucent scrim for API 26–30 or when no backdrop source is registered. */
    TranslucentFallback,
}

/** Visual parameters of one frosted-glass surface. */
@Immutable
data class GlassSpec(
    val blurRadius: Dp = 24.dp,
    /** Grain overlay opacity; breaks up banding in the blurred backdrop. */
    val noiseAlpha: Float = 0.045f,
    /** Peak opacity of the 1dp specular highlight along the top edge. */
    val highlightAlpha: Float = 0.22f,
    /** Height over which the specular highlight fades out. */
    val highlightFalloff: Dp = 18.dp,
    /** Minimum tint opacity when blur is unavailable so text stays legible over busy content. */
    val fallbackMinAlpha: Float = 0.94f,
)

/** Pure decision logic for glass rendering, unit-tested independently of the device. */
object GlassRendering {
    fun isBlurSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= Build.VERSION_CODES.S

    fun mode(sdkInt: Int, hasBackdropSource: Boolean, blurAllowed: Boolean = true): GlassMode =
        if (blurAllowed && hasBackdropSource && isBlurSupported(sdkInt)) GlassMode.Blur else GlassMode.TranslucentFallback

    /** Tint used when blur is not available: same hue, raised opacity. */
    fun fallbackTint(tint: Color, spec: GlassSpec): Color = tint.copy(alpha = max(tint.alpha, spec.fallbackMinAlpha))
}
