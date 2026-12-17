package com.aether.core.webrtc.video

/**
 * Splits the estimated uplink between audio and the video ladder (Phase 143). Audio is always funded first; the
 * remaining budget (with 15 % headroom for RTCP/FEC/retransmissions) enables simulcast rungs bottom-up, so the
 * 144p rung survives longest. SVC plans get their single encoding's bitrate clamped instead.
 */
object VideoBitrateController {
    private const val HEADROOM = 0.85

    /** Minimum share of a rung's target bitrate that must be available before the rung is switched on. */
    private const val ENABLE_FRACTION = 0.7

    fun allocate(plan: VideoSendPlan, availableOutgoingBps: Int, audioBps: Int): VideoSendPlan {
        if (!plan.enabled) return plan
        var budget = ((availableOutgoingBps * HEADROOM) - audioBps).toInt().coerceAtLeast(0)
        if (!plan.isSimulcast) {
            val layer = plan.layers.single()
            val floor = MIN_SVC_BPS
            val capped = budget.coerceAtMost(layer.maxBitrateBps)
            val adjusted = layer.copy(maxBitrateBps = capped.coerceAtLeast(floor), active = layer.active && budget >= floor)
            return plan.copy(layers = listOf(adjusted))
        }
        val layers = plan.layers.map { layer ->
            if (!layer.active) return@map layer
            val fits = budget >= layer.maxBitrateBps * ENABLE_FRACTION
            if (fits) {
                val granted = budget.coerceAtMost(layer.maxBitrateBps)
                budget -= granted
                layer.copy(maxBitrateBps = granted)
            } else {
                budget = 0
                layer.copy(active = false)
            }
        }
        return plan.copy(layers = layers)
    }

    /** Below this an SVC base layer cannot carry a recognisable 144p picture. */
    const val MIN_SVC_BPS = 30_000
}
