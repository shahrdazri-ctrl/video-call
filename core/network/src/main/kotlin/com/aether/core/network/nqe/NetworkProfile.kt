package com.aether.core.network.nqe

/**
 * The five operational link classes of master spec §4, ordered worst → best so profiles compare with `<`/`>`
 * (`profile <= SURVIVAL_2G` means "at most 2G").
 */
enum class NetworkProfile {
    /** No validated network. */
    OFFLINE,

    /** `< 50 kbps` OR `RTT > 600 ms` OR `loss > 15 %`. */
    SURVIVAL_2G,

    /** `50–300 kbps` OR `RTT 250–600 ms` OR `loss 5–15 %`. */
    CONSTRAINED_3G,

    /** `300 kbps – 5 Mbps`, `loss < 5 %`. */
    STANDARD_4G,

    /** Unmetered and `> 5 Mbps`. */
    UNLIMITED_WIFI,
    ;

    val isOnline: Boolean get() = this != OFFLINE
}

/** Physical transport of the default network, from `NetworkCapabilities.hasTransport`. */
enum class LinkTransport { NONE, WIFI, CELLULAR, ETHERNET, BLUETOOTH, VPN, OTHER }

/**
 * What Android's `ConnectivityManager` says about the default network.
 *
 * @property networkId `Network.getNetworkHandle()` of the default network; changes on every Wi-Fi ↔ cellular handover.
 * @property downstreamKbps / [upstreamKbps] the platform's (coarse) link bandwidth estimates, 0 when unknown.
 */
data class LinkSnapshot(
    val networkId: Long,
    val available: Boolean,
    val validated: Boolean,
    val notMetered: Boolean,
    val transport: LinkTransport,
    val downstreamKbps: Int,
    val upstreamKbps: Int,
    val blocked: Boolean = false,
) {
    /** Usable for WAN traffic: connected, captive-portal-free (VALIDATED) and not blocked by the system. */
    val usable: Boolean get() = available && validated && !blocked

    companion object {
        val NONE = LinkSnapshot(
            networkId = 0,
            available = false,
            validated = false,
            notMetered = false,
            transport = LinkTransport.NONE,
            downstreamKbps = 0,
            upstreamKbps = 0,
        )
    }
}

/**
 * Fused link metrics the classifier works on. `null` means "no evidence yet" (e.g. no RTT sample since the last
 * handover); the classifier then relies on the remaining signals only.
 */
data class NetworkMetrics(
    val link: LinkSnapshot,
    /** Effective downstream throughput: EWMA of measured transfers, else the platform estimate. */
    val throughputKbps: Double?,
    val rttMillis: Double?,
    /** Loss ratio 0..1 over the recent probe/frame window. */
    val lossRatio: Double?,
) {
    companion object {
        val OFFLINE = NetworkMetrics(LinkSnapshot.NONE, null, null, null)
    }
}
