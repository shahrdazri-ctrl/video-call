package com.aether.core.designsystem.wallpaper

import android.graphics.RuntimeShader
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MeshShaderCompileTest {

    /** RuntimeShader compiles AGSL eagerly and throws IllegalArgumentException on syntax/type errors. */
    @Test
    fun agslSourceCompilesAndAcceptsAllUniforms() {
        val shader = RuntimeShader(MeshGradientMath.agslSource)
        shader.setFloatUniform("iResolution", 100f, 200f)
        shader.setFloatUniform("iTime", 1.5f)
        (0 until MeshGradientMath.CONTROL_POINTS).forEach { shader.setColorUniform("c$it", android.graphics.Color.RED) }
    }
}
