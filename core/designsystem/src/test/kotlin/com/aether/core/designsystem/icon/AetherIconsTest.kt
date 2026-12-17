package com.aether.core.designsystem.icon

import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AetherIconsTest {

    @Test
    fun everyIconParsesAndStaysInsideTheGrid() {
        AetherIcon.entries.forEach { icon ->
            assertTrue("${icon.name} has no strokes", icon.paths.isNotEmpty())
            icon.paths.forEach { data ->
                val bounds = PathParser().parsePathString(data).toPath().getBounds()
                assertTrue("${icon.name} escapes the grid: $bounds", bounds.left >= 1.5f && bounds.top >= 1.5f)
                assertTrue("${icon.name} escapes the grid: $bounds", bounds.right <= 22.5f && bounds.bottom <= 22.5f)
            }
        }
    }

    @Test
    fun vectorsHaveRequestedSizeAndAreCached() {
        val regular = AetherIcons.vector(AetherIcon.Mic, AetherIconSize.Regular)
        val compact = AetherIcons.vector(AetherIcon.Mic, AetherIconSize.Compact)
        assertEquals(24.dp, regular.defaultWidth)
        assertEquals(20.dp, compact.defaultWidth)
        assertEquals(24f, compact.viewportWidth)
        assertSame(regular, AetherIcons.vector(AetherIcon.Mic, AetherIconSize.Regular))
    }
}
