package com.aether.core.designsystem.motion

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Pointer events run on the UI thread. Apply each delta immediately and animate only the release. */
@Stable
class DragOffset {
    var value by mutableFloatStateOf(0f)
        private set
    private var release: Job? = null

    fun moveTo(position: Float) {
        release?.cancel()
        release = null
        value = position
    }

    fun settle(scope: CoroutineScope, spec: AnimationSpec<Float>) {
        release?.cancel()
        if (value == 0f) return
        release = scope.launch {
            animate(value, 0f, animationSpec = spec) { position, _ -> value = position }
        }
    }
}
