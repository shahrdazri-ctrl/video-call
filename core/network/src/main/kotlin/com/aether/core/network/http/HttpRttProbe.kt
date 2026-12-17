package com.aether.core.network.http

import com.aether.core.network.nqe.RttProbe

/** Active NQE probe: a `GET /healthz` on the gateway (a few hundred bytes on the wire). */
class HttpRttProbe(private val stack: AetherHttpStack, private val config: NetworkConfig) : RttProbe {
    override suspend fun probe(): Boolean =
        stack.client().execute(HttpRequest.get(config.url("healthz"), headers = mapOf("Cache-Control" to "no-store"))).isSuccessful
}
