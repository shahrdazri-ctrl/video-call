package com.aether.core.network.nqe

/**
 * Pure mapping from [NetworkMetrics] to a [NetworkProfile] using the master spec §4 thresholds.
 *
 * `bias` tightens the thresholds for *upgrades* (hysteresis): with bias 0.2 a link must carry 20 % more bandwidth,
 * 20 % less RTT and 20 % less loss than the boundary before it is promoted, so a link hovering on a boundary does
 * not flap between profiles.
 */
object ProfileClassifier {
    const val SURVIVAL_MAX_KBPS = 50.0
    const val SURVIVAL_MIN_RTT_MS = 600.0
    const val SURVIVAL_MIN_LOSS = 0.15
    const val CONSTRAINED_MAX_KBPS = 300.0
    const val CONSTRAINED_MIN_RTT_MS = 250.0
    const val CONSTRAINED_MIN_LOSS = 0.05
    const val UNLIMITED_MIN_KBPS = 5_000.0

    fun classify(metrics: NetworkMetrics, bias: Double = 0.0): NetworkProfile {
        require(bias in 0.0..0.9)
        if (!metrics.link.usable) return NetworkProfile.OFFLINE
        val up = 1.0 + bias
        val down = 1.0 - bias
        val kbps = metrics.throughputKbps
        val rtt = metrics.rttMillis
        val loss = metrics.lossRatio
        val survival = (kbps != null && kbps < SURVIVAL_MAX_KBPS * up) ||
            (rtt != null && rtt > SURVIVAL_MIN_RTT_MS * down) ||
            (loss != null && loss > SURVIVAL_MIN_LOSS * down)
        if (survival) return NetworkProfile.SURVIVAL_2G
        val constrained = (kbps != null && kbps < CONSTRAINED_MAX_KBPS * up) ||
            (rtt != null && rtt >= CONSTRAINED_MIN_RTT_MS * down) ||
            (loss != null && loss >= CONSTRAINED_MIN_LOSS * down)
        if (constrained) return NetworkProfile.CONSTRAINED_3G
        val unlimited = metrics.link.notMetered && kbps != null && kbps > UNLIMITED_MIN_KBPS * up
        return if (unlimited) NetworkProfile.UNLIMITED_WIFI else NetworkProfile.STANDARD_4G
    }
}
