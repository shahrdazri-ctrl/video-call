package com.aether.core.designsystem.adaptive

import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AetherPaneDirectiveTest {
    private val density = Density(2f)

    private fun info(widthDp: Float, heightDp: Float, posture: Posture = Posture()) =
        WindowAdaptiveInfo(WindowSizeClass.compute(widthDp, heightDp), posture)

    @Test
    fun `window classes follow material breakpoints`() {
        assertEquals(AetherWindowClass.Compact, AetherWindowClass.from(WindowSizeClass.compute(411f, 891f)))
        assertEquals(AetherWindowClass.Medium, AetherWindowClass.from(WindowSizeClass.compute(700f, 891f)))
        assertEquals(AetherWindowClass.Expanded, AetherWindowClass.from(WindowSizeClass.compute(1280f, 800f)))
    }

    @Test
    fun `phones show one pane and tablets two`() {
        assertEquals(1, AetherPaneDirective.calculate(info(411f, 891f), density).maxHorizontalPartitions)
        assertEquals(1, AetherPaneDirective.calculate(info(700f, 891f), density).maxHorizontalPartitions)
        val tablet = AetherPaneDirective.calculate(info(1280f, 800f), density)
        assertEquals(2, tablet.maxHorizontalPartitions)
        assertEquals(AetherPaneDirective.DefaultSpacer, tablet.horizontalPartitionSpacerSize)
        assertTrue(tablet.excludedBounds.isEmpty())
    }

    @Test
    fun `separating vertical hinge splits panes and widens the spacer to the hinge`() {
        val hinge = AetherPaneDirective.hinge(Rect(1340f, 0f, 1420f, 1800f), vertical = true)
        val directive = AetherPaneDirective.calculate(info(700f, 900f, Posture(false, listOf(hinge))), density)
        assertEquals(2, directive.maxHorizontalPartitions)
        assertEquals(40.dp, directive.horizontalPartitionSpacerSize)
        assertEquals(listOf(hinge.bounds), directive.excludedBounds)
    }

    @Test
    fun `thin hinges keep the default spacer`() {
        val hinge = AetherPaneDirective.hinge(Rect(1400f, 0f, 1400f, 1800f), vertical = true)
        assertEquals(AetherPaneDirective.DefaultSpacer, AetherPaneDirective.hingeAwareSpacer(hinge, density, vertical = true))
    }

    @Test
    fun `tabletop posture adds a vertical partition`() {
        val hinge = AetherPaneDirective.hinge(Rect(0f, 900f, 1800f, 960f), vertical = false)
        val directive = AetherPaneDirective.calculate(info(900f, 900f, Posture(true, listOf(hinge))), density)
        assertEquals(2, directive.maxVerticalPartitions)
        assertEquals(30.dp, directive.verticalPartitionSpacerSize)
    }
}
