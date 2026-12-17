package com.aether.core.designsystem.scaffold

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Draws the app edge-to-edge behind fully transparent system bars. Aether paints its own translucent scrims
 * (see [AetherScaffold]) so bars stay legible over wallpaper on every API level.
 */
fun Window.enableAetherEdgeToEdge(darkTheme: Boolean) {
    WindowCompat.setDecorFitsSystemWindows(this, false)
    @Suppress("DEPRECATION")
    statusBarColor = Color.TRANSPARENT
    @Suppress("DEPRECATION")
    navigationBarColor = Color.TRANSPARENT
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        isNavigationBarContrastEnforced = false
        isStatusBarContrastEnforced = false
    }
    WindowCompat.getInsetsController(this, decorView).apply {
        isAppearanceLightStatusBars = !darkTheme
        isAppearanceLightNavigationBars = !darkTheme
    }
}

/** Applies [enableAetherEdgeToEdge] to the hosting activity and keeps bar icon contrast in sync with the theme. */
@Composable
fun AetherSystemBarsEffect(darkTheme: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, darkTheme) {
        if (!view.isInEditMode) view.context.findActivity()?.window?.enableAetherEdgeToEdge(darkTheme)
        onDispose { }
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Pure IME animation arithmetic. */
object ImeProgress {
    /** Fraction of the keyboard currently shown, from the animated inset between [start] and [end] heights. */
    fun fraction(current: Int, start: Int, end: Int): Float {
        val target = maxOf(start, end)
        if (target <= 0) return 0f
        return (current.toFloat() / target).coerceIn(0f, 1f)
    }
}

/**
 * Frame-synchronised IME state from [WindowInsetsAnimationCompat]. Chat lists use [progress] to glide content
 * with the keyboard on the exact frames the system animates it.
 */
@Stable
class ImeAnimationState {
    /** 0 = keyboard hidden, 1 = fully shown, animated per frame. */
    var progress by mutableFloatStateOf(0f)
        internal set

    /** Current IME height in pixels (animated). */
    var heightPx by mutableFloatStateOf(0f)
        internal set

    var isAnimating by mutableStateOf(false)
        internal set

    /** Where the running animation ends (true = keyboard opening). */
    var targetVisible by mutableStateOf(false)
        internal set

    internal fun callback(): WindowInsetsAnimationCompat.Callback =
        object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            private var startHeight = 0
            private var endHeight = 0

            override fun onPrepare(animation: WindowInsetsAnimationCompat) {
                if (animation.typeMask and WindowInsetsCompat.Type.ime() != 0) isAnimating = true
            }

            override fun onStart(
                animation: WindowInsetsAnimationCompat,
                bounds: WindowInsetsAnimationCompat.BoundsCompat,
            ): WindowInsetsAnimationCompat.BoundsCompat {
                if (animation.typeMask and WindowInsetsCompat.Type.ime() != 0) {
                    startHeight = heightPx.toInt()
                    endHeight = bounds.upperBound.bottom
                    targetVisible = endHeight > startHeight
                }
                return bounds
            }

            override fun onProgress(
                insets: WindowInsetsCompat,
                runningAnimations: MutableList<WindowInsetsAnimationCompat>,
            ): WindowInsetsCompat {
                if (runningAnimations.any { it.typeMask and WindowInsetsCompat.Type.ime() != 0 }) {
                    update(insets)
                }
                return insets
            }

            override fun onEnd(animation: WindowInsetsAnimationCompat) {
                if (animation.typeMask and WindowInsetsCompat.Type.ime() != 0) isAnimating = false
            }

            private fun update(insets: WindowInsetsCompat) {
                val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
                val current = (ime - nav).coerceAtLeast(0)
                heightPx = current.toFloat()
                progress = ImeProgress.fraction(current, startHeight, endHeight - nav)
            }
        }

    internal fun applySettled(insets: WindowInsetsCompat) {
        if (isAnimating) return
        val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
        val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
        heightPx = (ime - nav).coerceAtLeast(0).toFloat()
        val visible = insets.isVisible(WindowInsetsCompat.Type.ime())
        targetVisible = visible
        progress = if (visible) 1f else 0f
    }
}

val LocalImeAnimationState = staticCompositionLocalOf { ImeAnimationState() }

/**
 * Installs the IME animation callback on the window's root view (not the Compose view, whose own callback drives
 * `WindowInsets.ime`). `DISPATCH_MODE_CONTINUE_ON_SUBTREE` keeps Compose's callback receiving every frame.
 */
@Composable
fun rememberImeAnimationState(): ImeAnimationState {
    val view = LocalView.current
    val state = remember { ImeAnimationState() }
    DisposableEffect(view) {
        val root: View = view.rootView
        ViewCompat.setWindowInsetsAnimationCallback(root, state.callback())
        ViewCompat.getRootWindowInsets(root)?.let(state::applySettled)
        onDispose { ViewCompat.setWindowInsetsAnimationCallback(root, null) }
    }
    return state
}
