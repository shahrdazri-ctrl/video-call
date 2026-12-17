package com.aether.core.network.metering

import com.aether.core.network.http.AetherHttpClient
import com.aether.core.network.http.HttpRequest
import com.aether.core.network.http.HttpResponse
import com.aether.core.network.http.TrafficCategory
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.Source
import okio.buffer

/** Counts the decoded (uncompressed) request and response bodies of every call: the "raw" view of the meter. */
class MeteredHttpClient(private val delegate: AetherHttpClient, private val meter: BandwidthMeter) : AetherHttpClient {
    override val engine get() = delegate.engine

    override suspend fun execute(request: HttpRequest): HttpResponse {
        val sent = request.body?.size?.toLong() ?: 0L
        val response = try {
            delegate.execute(request)
        } catch (e: java.io.IOException) {
            meter.recordRaw(request.category, sent, 0)
            throw e
        }
        meter.recordRaw(request.category, sent, response.body.size.toLong())
        return response
    }
}

/**
 * OkHttp network interceptor counting what actually crosses the socket: headers plus the still-encoded
 * (gzip/brotli) bodies, before `BridgeInterceptor`/`BrotliInterceptor` decode them. Category comes from the
 * request's [TrafficCategory] tag (set by `OkHttpAetherClient`), [TrafficCategory.OTHER] when absent.
 */
class OkHttpWireMeterInterceptor(private val meter: BandwidthMeter) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val category = request.tag(TrafficCategory::class.java) ?: TrafficCategory.OTHER
        val sent = request.headers.byteCount() + REQUEST_LINE_ESTIMATE + (request.body?.contentLength()?.coerceAtLeast(0) ?: 0)
        val response = try {
            chain.proceed(request)
        } catch (e: java.io.IOException) {
            meter.recordWire(category, sent, 0)
            throw e
        }
        meter.recordWire(category, sent, response.headers.byteCount() + STATUS_LINE_ESTIMATE)
        val body = response.body
        val counting = object : ForwardingSource(body.source()) {
            override fun read(sink: Buffer, byteCount: Long): Long = super.read(sink, byteCount).also { n ->
                if (n > 0) meter.recordWire(category, 0, n)
            }
        }
        return response.newBuilder().body((counting as Source).buffer().asResponseBody(body.contentType(), body.contentLength())).build()
    }

    private companion object {
        /** Request/status lines are not part of `Headers.byteCount()`; a fixed estimate keeps totals honest. */
        const val REQUEST_LINE_ESTIMATE = 64L
        const val STATUS_LINE_ESTIMATE = 16L
    }
}
