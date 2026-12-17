package com.aether.core.designsystem.placeholder

import java.util.Base64
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThumbHashRendererTest {

    private val hash = ThumbHashBytes(Base64.getDecoder().decode("4PcFnJqIiIiAiIeHeHeAhweoiA=="))

    @Test
    fun rendersOnDispatcherAndCaches() = runTest {
        val renderer = ThumbHashRenderer(StandardTestDispatcher(testScheduler), maxEntries = 2)
        assertNull(renderer.cached(hash))
        val bitmap = renderer.render(hash)
        assertEquals(32, bitmap.width)
        assertEquals(18, bitmap.height)
        assertSame(bitmap, renderer.cached(hash))
        assertSame(bitmap, renderer.render(hash))
        renderer.evictAll()
        assertNull(renderer.cached(hash))
    }
}
