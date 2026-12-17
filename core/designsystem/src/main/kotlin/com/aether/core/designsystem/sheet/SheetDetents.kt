package com.aether.core.designsystem.sheet

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.MutatorMutex
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** Resting heights of a sheet as a fraction of its container. */
enum class SheetDetent(val fraction: Float) {
    Hidden(0f),
    Peek(0.32f),
    Half(0.56f),
    Expanded(0.92f),
}

/** Pure settle logic for detent snapping, unit-tested. */
object SheetDetentResolver {
    /** Fling speed (container heights per second) above which the sheet moves to the next detent in that direction. */
    const val FLING_THRESHOLD = 1.2f

    /**
     * Picks the detent to settle on. [velocity] is in container-heights per second, positive = growing (finger up).
     * Fast flings advance one detent in their direction; slow releases snap to the nearest detent.
     */
    fun settle(fraction: Float, velocity: Float, detents: List<SheetDetent>): SheetDetent {
        require(detents.isNotEmpty()) { "At least one detent is required" }
        val sorted = detents.sortedBy { it.fraction }
        return when {
            velocity > FLING_THRESHOLD -> sorted.firstOrNull { it.fraction > fraction + EPSILON } ?: sorted.last()
            velocity < -FLING_THRESHOLD -> sorted.lastOrNull { it.fraction < fraction - EPSILON } ?: sorted.first()
            else -> sorted.minBy { abs(it.fraction - fraction) }
        }
    }

    private const val EPSILON = 0.01f
}

/** Visible-height state of an [AetherBottomSheet], expressed as a fraction of the container height. */
@Stable
class AetherSheetState(
    initial: SheetDetent,
    val detents: ImmutableList<SheetDetent>,
) {
    init {
        require(SheetDetent.Hidden in detents) { "Detents must include Hidden so the sheet can be dismissed" }
    }

    private val mutex = MutatorMutex()

    /** Visible height as a fraction of the container; written by drags synchronously and by animations per frame. */
    var currentFraction: Float by mutableFloatStateOf(initial.fraction)
        private set

    var target: SheetDetent by mutableStateOf(initial)
        private set

    val isVisible: Boolean get() = currentFraction > 0f || target != SheetDetent.Hidden
    val maxFraction: Float get() = detents.maxOf { it.fraction }
    val minVisibleDetent: SheetDetent get() = detents.filter { it != SheetDetent.Hidden }.minBy { it.fraction }

    suspend fun animateTo(detent: SheetDetent, spec: AnimationSpec<Float>, initialVelocity: Float = 0f) {
        target = detent
        mutex.mutate {
            animate(currentFraction, detent.fraction, initialVelocity, spec) { value, _ -> currentFraction = value }
        }
    }

    /** Moves the sheet by [deltaFraction] immediately (drag / nested scroll); returns the delta actually applied. */
    fun dispatchRawDelta(deltaFraction: Float): Float {
        val before = currentFraction
        currentFraction = (before + deltaFraction).coerceIn(0f, maxFraction)
        return currentFraction - before
    }

    /** Cancels any running settle animation so a new gesture takes over without a fight. */
    suspend fun stopAnimation() = mutex.mutate(MutatePriority.UserInput) { }

    suspend fun settle(velocityFraction: Float, spec: AnimationSpec<Float>): SheetDetent {
        val detent = SheetDetentResolver.settle(currentFraction, velocityFraction, detents)
        animateTo(detent, spec, velocityFraction)
        return detent
    }

    /** True when resting exactly on a detent (no drag in progress). */
    val isSettled: Boolean get() = detents.any { it.fraction == currentFraction }

    /** Next larger detent, wrapping to the smallest visible one (accessibility handle action). */
    fun nextDetent(): SheetDetent {
        val visible = detents.filter { it != SheetDetent.Hidden }.sortedBy { it.fraction }
        return visible.firstOrNull { it.fraction > target.fraction } ?: visible.first()
    }
}

@Composable
fun rememberAetherSheetState(
    initial: SheetDetent = SheetDetent.Hidden,
    detents: ImmutableList<SheetDetent> = persistentListOf(SheetDetent.Hidden, SheetDetent.Half, SheetDetent.Expanded),
): AetherSheetState = remember(detents) { AetherSheetState(initial, detents) }
