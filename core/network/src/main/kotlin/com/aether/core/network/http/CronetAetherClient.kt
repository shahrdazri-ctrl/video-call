package com.aether.core.network.http

import com.aether.core.network.metering.BandwidthMeter
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import org.chromium.net.CronetEngine
import org.chromium.net.CronetException
import org.chromium.net.RequestFinishedInfo
import org.chromium.net.UploadDataProviders
import org.chromium.net.UrlRequest
import org.chromium.net.UrlResponseInfo

/**
 * [AetherHttpClient] over Chromium Cronet: QUIC/HTTP3 with 0-RTT resumption, HTTP/2 fallback, Brotli, and the
 * engine-level public-key pins configured by [CronetEngineFactory].
 */
class CronetAetherClient(
    private val cronet: CronetEngine,
    private val executor: Executor,
    private val meter: BandwidthMeter? = null,
) : AetherHttpClient {
    override val engine = HttpEngineKind.CRONET

    override suspend fun execute(request: HttpRequest): HttpResponse = suspendCancellableCoroutine { cont ->
        val collector = CronetResponseCollector(cont, request.maxResponseBytes)
        val builder = cronet.newUrlRequestBuilder(request.url, collector, executor)
            .setHttpMethod(request.method)
            .setPriority(priorityOf(request.category))
        request.headers.forEach { (k, v) -> builder.addHeader(k, v) }
        meter?.let { builder.setRequestFinishedListener(CronetWireMeter(it, request.category, executor)) }
        request.body?.let { body ->
            builder.addHeader("Content-Type", request.contentType ?: "application/octet-stream")
            builder.setUploadDataProvider(UploadDataProviders.create(body), executor)
        }
        val urlRequest = builder.build()
        cont.invokeOnCancellation { urlRequest.cancel() }
        urlRequest.start()
    }

    private fun priorityOf(category: TrafficCategory): Int = when (category) {
        TrafficCategory.MESSAGES, TrafficCategory.VOICE_CALLS, TrafficCategory.VIDEO_CALLS -> UrlRequest.Builder.REQUEST_PRIORITY_HIGHEST
        TrafficCategory.MEDIA, TrafficCategory.SYNC, TrafficCategory.OTHER -> UrlRequest.Builder.REQUEST_PRIORITY_MEDIUM
        TrafficCategory.STORIES, TrafficCategory.BACKUP -> UrlRequest.Builder.REQUEST_PRIORITY_LOW
    }
}

/** Bridges Cronet's callback API to a continuation, buffering the body up to [maxBytes]. */
internal class CronetResponseCollector(
    private val cont: CancellableContinuation<HttpResponse>,
    private val maxBytes: Int,
) : UrlRequest.Callback() {
    private val body = ByteArrayOutputStream()

    override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
        // The gateway never redirects; following one could leak the bearer token to another origin.
        request.cancel()
        fail(IOException("unexpected redirect (${info.httpStatusCode})"))
    }

    override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
        request.read(ByteBuffer.allocateDirect(READ_BUFFER))
    }

    override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, byteBuffer: ByteBuffer) {
        byteBuffer.flip()
        if (body.size() + byteBuffer.remaining() > maxBytes) {
            request.cancel()
            fail(ResponseTooLargeException(maxBytes))
            return
        }
        val chunk = ByteArray(byteBuffer.remaining())
        byteBuffer.get(chunk)
        body.write(chunk)
        byteBuffer.clear()
        request.read(byteBuffer)
    }

    override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
        if (!cont.isActive) return
        val headers = info.allHeaders.entries.associate { (k, v) -> k.lowercase() to v.toList() }
        cont.resume(HttpResponse(info.httpStatusCode, headers, body.toByteArray(), info.negotiatedProtocol, HttpEngineKind.CRONET))
    }

    override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: CronetException) {
        fail(error)
    }

    override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
        fail(IOException("request cancelled"))
    }

    private fun fail(error: IOException) {
        if (cont.isActive) cont.resumeWithException(error)
    }

    private companion object {
        const val READ_BUFFER = 32 * 1024
    }
}

/** Wire bytes (headers + compressed bodies, QUIC/TLS framing excluded) as Cronet measured them. */
internal class CronetWireMeter(
    private val meter: BandwidthMeter,
    private val category: TrafficCategory,
    executor: Executor,
) : RequestFinishedInfo.Listener(executor) {
    override fun onRequestFinished(requestInfo: RequestFinishedInfo) {
        val metrics = requestInfo.metrics
        meter.recordWire(category, sent = metrics.sentByteCount ?: 0, received = metrics.receivedByteCount ?: 0)
    }
}
