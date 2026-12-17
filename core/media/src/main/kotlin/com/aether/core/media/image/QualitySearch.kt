package com.aether.core.media.image

/**
 * Size-targeting search for lossy encoders (Phase 122): finds the highest quality whose output fits a byte budget
 * by binary search (≤ 7 encodes for a 30..95 range), and when even the floor quality overflows, shrinks the
 * resolution by [downscaleStep] and searches again. Encoder-agnostic, so it drives WebP and AVIF alike.
 */
object QualitySearch {
    class Outcome(val bytes: ByteArray, val quality: Int, val scale: Float, val encodes: Int) {
        val fitsBudget: Boolean get() = scale > 0f
    }

    /**
     * @param encode encodes at (quality, scale) where scale ∈ (0, 1] multiplies the tier's base resolution.
     * @return the best fitting result; if nothing fits even at [minScale] the smallest attempt is returned with
     *   [Outcome.scale] negated, so callers can tell (and log) the budget was missed.
     */
    fun search(
        targetBytes: Int,
        minQuality: Int = 30,
        maxQuality: Int = 92,
        minScale: Float = 0.35f,
        downscaleStep: Float = 0.8f,
        encode: (quality: Int, scale: Float) -> ByteArray,
    ): Outcome {
        require(targetBytes > 0 && minQuality in 0..maxQuality && maxQuality <= 100) { "bad search bounds" }
        var scale = 1f
        var encodes = 0
        var smallest: Pair<ByteArray, Int>? = null
        while (true) {
            var lo = minQuality
            var hi = maxQuality
            var best: Pair<ByteArray, Int>? = null
            while (lo <= hi) {
                val mid = (lo + hi + 1) / 2
                val out = encode(mid, scale)
                encodes++
                if (smallest == null || out.size < smallest.first.size) smallest = out to mid
                if (out.size <= targetBytes) {
                    best = out to mid
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            if (best != null) return Outcome(best.first, best.second, scale, encodes)
            val next = scale * downscaleStep
            if (next < minScale) break
            scale = next
        }
        val fallback = checkNotNull(smallest)
        return Outcome(fallback.first, fallback.second, -scale, encodes)
    }
}
