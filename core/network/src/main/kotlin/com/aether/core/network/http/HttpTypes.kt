package com.aether.core.network.http

import java.io.IOException

/** Which engine served a request. */
enum class HttpEngineKind { CRONET, OKHTTP }

/** Traffic class for the bandwidth meter (Phase 075). */
enum class TrafficCategory {
    MESSAGES,
    VOICE_CALLS,
    VIDEO_CALLS,
    MEDIA,
    STORIES,

    /** Encrypted cloud backup objects. */
    BACKUP,

    /** Key directory, prekeys, link previews and other account/sync REST traffic. */
    SYNC,
    OTHER,
}

/** A buffered HTTP request. Bodies are small (REST JSON, protobuf, one 64 KB media chunk). */
class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
    val contentType: String? = null,
    val category: TrafficCategory = TrafficCategory.OTHER,
    /** Bound for the buffered response body; larger responses fail with [ResponseTooLargeException]. */
    val maxResponseBytes: Int = DEFAULT_MAX_RESPONSE,
) {
    init {
        require(method.isNotBlank())
        require(body == null || method != "GET") { "GET requests carry no body" }
    }

    companion object {
        const val DEFAULT_MAX_RESPONSE = 8 shl 20

        fun get(url: String, headers: Map<String, String> = emptyMap(), category: TrafficCategory = TrafficCategory.OTHER) =
            HttpRequest("GET", url, headers, category = category)
    }
}

class HttpResponse(
    val code: Int,
    /** Header names are lower-cased. */
    val headers: Map<String, List<String>>,
    val body: ByteArray,
    /** Negotiated protocol as reported by the engine (`h3`, `h2`, `http/1.1`, `quic/1+spdy/3`...). */
    val protocol: String,
    val engine: HttpEngineKind,
) {
    val isSuccessful: Boolean get() = code in SUCCESS_RANGE

    fun header(name: String): String? = headers[name.lowercase()]?.firstOrNull()

    private companion object {
        val SUCCESS_RANGE = 200..299
    }
}

class ResponseTooLargeException(limit: Int) : IOException("response exceeds $limit bytes")

/** REST and chunked-media HTTP client; Cronet (QUIC/HTTP3) when available, OkHttp otherwise. */
interface AetherHttpClient {
    val engine: HttpEngineKind

    /** Executes [request]; throws [IOException] on transport failure. Non-2xx statuses are returned, not thrown. */
    suspend fun execute(request: HttpRequest): HttpResponse
}
