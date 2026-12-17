package com.aether.core.webrtc.ice

/**
 * Privacy policy for call connectivity, bound in `:app` to the "Protect IP address in calls" preference. When
 * [relayOnly] is true, ICE gathers relay candidates only (`iceTransportPolicy = relay`), so peers and SFUs only ever
 * see the TURN server's address, never the device's. Read once per connection attempt.
 */
fun interface CallPrivacyPolicy {
    suspend fun relayOnly(): Boolean

    companion object {
        val DIRECT_ALLOWED = CallPrivacyPolicy { false }
    }
}
