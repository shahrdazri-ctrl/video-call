package com.aether.core.network.http

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionSpec
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.TlsVersion
import okhttp3.brotli.BrotliInterceptor

/**
 * Builds the shared [OkHttpClient]: TLS 1.3 preferred (the gateway accepts nothing older; TLS 1.2 is offered only
 * so pre-Android-10 handshakes fail with a clear server alert instead of a client-side spec mismatch), HTTP/2,
 * Brotli response decoding, certificate pins, and the given application/network interceptors (bandwidth meter,
 * chaos harness in debug builds).
 */
object OkHttpClientFactory {
    private val tlsSpec: ConnectionSpec = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
        .tlsVersions(TlsVersion.TLS_1_3, TlsVersion.TLS_1_2)
        .build()

    fun create(
        pinning: CertificatePinningPolicy,
        interceptors: List<Interceptor> = emptyList(),
        networkInterceptors: List<Interceptor> = emptyList(),
        configure: OkHttpClient.Builder.() -> Unit = {},
    ): OkHttpClient = OkHttpClient.Builder()
        .connectionSpecs(listOf(tlsSpec))
        .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
        .certificatePinner(pinning.okHttpPinner())
        .connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS)
        .writeTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .addInterceptor(BrotliInterceptor)
        .apply { interceptors.forEach { addInterceptor(it) } }
        .apply { networkInterceptors.forEach { addNetworkInterceptor(it) } }
        .apply(configure)
        .build()

    // 2G links: 800 ms RTT plus TLS 1.3 (1-RTT) plus TCP slow start still fit comfortably.
    private const val CONNECT_TIMEOUT_S = 20L
    private const val READ_TIMEOUT_S = 45L
}

/** [AetherHttpClient] over OkHttp (fallback when the Play Services Cronet provider is unavailable). */
class OkHttpAetherClient(private val client: OkHttpClient) : AetherHttpClient {
    override val engine = HttpEngineKind.OKHTTP

    override suspend fun execute(request: HttpRequest): HttpResponse {
        val okRequest = Request.Builder()
            .url(request.url)
            .apply { request.headers.forEach { (k, v) -> header(k, v) } }
            .tag(TrafficCategory::class.java, request.category)
            .method(request.method, request.body?.toRequestBody(request.contentType?.toMediaTypeOrNull()))
            .build()
        val call = client.newCall(okRequest)
        val response = call.await()
        return response.use { r ->
            val body = r.body.source().let { source ->
                if (source.request(request.maxResponseBytes.toLong() + 1)) {
                    throw ResponseTooLargeException(request.maxResponseBytes)
                }
                source.readByteArray()
            }
            HttpResponse(
                code = r.code,
                headers = r.headers.toMultimap(),
                body = body,
                protocol = r.protocol.toString(),
                engine = engine,
            )
        }
    }
}

/** Suspends until [Call] completes; cancelling the coroutine cancels the call. */
suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onResponse(call: Call, response: Response) {
                cont.resume(response) { _, value, _ -> value.close() }
            }

            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }
        },
    )
}
