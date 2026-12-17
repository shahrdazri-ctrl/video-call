package com.aether.core.network.chaos

import java.io.IOException
import java.net.SocketException
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer

/**
 * OkHttp side of the chaos simulator (install as a network interceptor so it sees wire bytes): airplane flaps
 * fail calls as unreachable, resets throw `ECONNRESET`, and request/response bytes are clocked through the
 * shared [ChaosNetwork] links, response bodies chunk by chunk.
 */
class ChaosNetworkInterceptor(private val network: () -> ChaosNetwork?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val net = network() ?: return chain.proceed(chain.request())
        if (net.isDown()) throw IOException("chaos: network is unreachable (airplane mode)")
        if (net.drawReset()) throw SocketException("chaos: connection reset")
        val request = chain.request()
        val up = request.headers.byteCount() + (request.body?.contentLength()?.coerceAtLeast(0) ?: 0)
        net.time.blockUntil(net.uplink.schedule(up).deliverAt)
        val response = chain.proceed(request)
        net.time.blockUntil(net.downlink.schedule(response.headers.byteCount()).deliverAt)
        val body = response.body
        val throttled = object : ForwardingSource(body.source()) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                val n = super.read(sink, minOf(byteCount, CHUNK))
                if (n > 0) net.time.blockUntil(net.downlink.schedule(n, firstByte = false).deliverAt)
                if (net.isDown()) throw SocketException("chaos: connection lost (airplane mode)")
                return n
            }
        }
        return response.newBuilder().body(throttled.buffer().asResponseBody(body.contentType(), body.contentLength())).build()
    }

    private companion object {
        const val CHUNK = 1_400L
    }
}

/** Dev-build switch for the simulator (e.g. from a debug settings screen); `null` config = real network. */
class ChaosController {
    @Volatile
    var network: ChaosNetwork? = null
        private set

    fun enable(config: ChaosConfig) {
        network = ChaosNetwork(config)
    }

    fun disable() {
        network = null
    }
}
