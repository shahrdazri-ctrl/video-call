package com.aether.core.designsystem.wallpaper

import androidx.compose.ui.geometry.Offset
import kotlin.math.cos
import kotlin.math.sin

/**
 * Shared choreography for the procedural mesh. The AGSL shader and the Canvas fallback are both generated from the
 * same Lissajous orbits so every API level shows the same composition.
 */
object MeshGradientMath {
    const val CONTROL_POINTS = 4

    /** Distance bias that keeps weights finite at a control point. */
    const val WEIGHT_EPSILON = 0.02f

    /** Time used for the static snapshot (a pleasant, well-spread arrangement). */
    const val STATIC_TIME_SECONDS = 7.5f

    /** Orbit of one control point in normalised [0, 1] space. */
    data class Orbit(
        val centerX: Float,
        val centerY: Float,
        val amplitudeX: Float,
        val amplitudeY: Float,
        val frequencyX: Float,
        val frequencyY: Float,
        val phase: Float,
    )

    val orbits: List<Orbit> = listOf(
        Orbit(0.22f, 0.20f, 0.16f, 0.12f, 0.31f, 0.27f, 0.0f),
        Orbit(0.80f, 0.28f, 0.14f, 0.18f, 0.23f, 0.35f, 1.7f),
        Orbit(0.28f, 0.82f, 0.18f, 0.12f, 0.29f, 0.21f, 3.1f),
        Orbit(0.76f, 0.76f, 0.15f, 0.16f, 0.19f, 0.33f, 4.4f),
    )

    fun controlPoint(index: Int, timeSeconds: Float): Offset {
        val o = orbits[index]
        return Offset(
            x = o.centerX + o.amplitudeX * sin(timeSeconds * o.frequencyX + o.phase),
            y = o.centerY + o.amplitudeY * cos(timeSeconds * o.frequencyY + o.phase),
        )
    }

    fun controlPoints(timeSeconds: Float): List<Offset> = List(CONTROL_POINTS) { controlPoint(it, timeSeconds) }

    /** Normalised inverse-square-distance weights of [point] against [controls]; sums to 1. */
    fun weights(point: Offset, controls: List<Offset>): FloatArray {
        val raw = FloatArray(controls.size) { i ->
            val d = (point - controls[i]).getDistanceSquared()
            1f / (d + WEIGHT_EPSILON)
        }
        val total = raw.sum()
        for (i in raw.indices) raw[i] /= total
        return raw
    }

    /** AGSL source; orbit constants are injected so the GPU path matches [controlPoint] exactly. */
    val agslSource: String by lazy {
        val points = orbits.mapIndexed { i, o ->
            "    float2 p$i = float2(${o.centerX} + ${o.amplitudeX} * sin(iTime * ${o.frequencyX} + ${o.phase}), " +
                "${o.centerY} + ${o.amplitudeY} * cos(iTime * ${o.frequencyY} + ${o.phase}));\n" +
                "    float w$i = 1.0 / (dot(uv - p$i, uv - p$i) + $WEIGHT_EPSILON);\n"
        }.joinToString("")
        """
        uniform float2 iResolution;
        uniform float iTime;
        layout(color) uniform half4 c0;
        layout(color) uniform half4 c1;
        layout(color) uniform half4 c2;
        layout(color) uniform half4 c3;

        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / iResolution;
            uv += 0.035 * float2(sin(uv.y * 5.0 + iTime * 0.45), cos(uv.x * 4.0 + iTime * 0.38));
        $points
            half4 color = (c0 * w0 + c1 * w1 + c2 * w2 + c3 * w3) / (w0 + w1 + w2 + w3);
            float grain = fract(sin(dot(fragCoord, float2(12.9898, 78.233))) * 43758.5453);
            color.rgb += half3((grain - 0.5) / 255.0);
            return color;
        }
        """.trimIndent()
    }
}
