package com.aether.core.designsystem.wallpaper

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MeshSnapshotCacheTest {

    private val colors = listOf(Color(0xFF0B0D12), Color(0xFF4F46E5), Color(0xFFEC4899), Color(0xFF10B981))

    @Test
    fun rendersOnceAndServesFromCache() = runTest {
        MeshSnapshotCache.clear()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val key = MeshSnapshotKey(colors.map { it.hashCode() }, 32, 48, MeshGradientMath.STATIC_TIME_SECONDS)
        val first = MeshSnapshotCache.obtain(key, colors, dispatcher)
        val second = MeshSnapshotCache.obtain(key, colors, dispatcher)
        assertSame(first, second)
        val pixels = first.toPixelMap()
        assertNotEquals("mesh must not be a flat fill", pixels[0, 0], pixels[31, 47])
    }
}
