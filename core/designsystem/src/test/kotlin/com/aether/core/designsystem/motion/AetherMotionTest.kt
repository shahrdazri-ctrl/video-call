package com.aether.core.designsystem.motion

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AetherMotionTest {

    @Test
    fun `all spring tokens use MediumLow stiffness and 0_78 damping`() {
        AetherSpringToken.entries.forEach { token ->
            val spec = AetherMotion.springFor<Float>(token)
            assertEquals(Spring.StiffnessMediumLow, spec.stiffness)
            assertEquals(0.78f, spec.dampingRatio)
        }
    }

    @Test
    fun `normal motion yields springs`() {
        val scheme = AetherMotionScheme(1f)
        assertFalse(scheme.reducedMotion)
        assertTrue(scheme.bubblePop<Float>() is SpringSpec)
        assertTrue(scheme.ambientAnimationsEnabled)
    }

    @Test
    fun `zero animator scale collapses every spec to snap`() {
        val scheme = AetherMotionScheme(0f)
        assertTrue(scheme.reducedMotion)
        AetherSpringToken.entries.forEach { assertTrue(scheme.spec<Float>(it) is SnapSpec) }
        assertTrue(scheme.fade<Float>() is SnapSpec)
        assertFalse(scheme.ambientAnimationsEnabled)
    }

    @Test
    fun `slow but non zero scale is not reduced`() {
        assertFalse(ReducedMotion.isReduced(0.5f))
        assertFalse(ReducedMotion.isReduced(10f))
    }
}
