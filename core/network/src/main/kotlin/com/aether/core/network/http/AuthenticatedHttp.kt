package com.aether.core.network.http

import com.aether.core.network.relay.AuthTokenProvider
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** A non-2xx API response; [errorCode] is the backend's machine-readable `code` (e.g. `not_found`, `rate_limited`). */
class ApiException(val status: Int, val errorCode: String?, val retryAfterMillis: Long? = null) :
    IOException("api error $status ${errorCode.orEmpty()}") {
    /** 5xx, 408 and 429 are worth retrying; other 4xx are permanent. */
    val retryable: Boolean get() = status >= SERVER_ERROR || status == TIMEOUT || status == TOO_MANY_REQUESTS

    private companion object {
        const val SERVER_ERROR = 500
        const val TIMEOUT = 408
        const val TOO_MANY_REQUESTS = 429
    }
}

/**
 * REST calls against the Aether API with the device's bearer token: one transparent token refresh on 401, typed
 * [ApiException] for other failures. Used by prekey, backup, link-preview and push-fetch clients.
 */
class AuthenticatedHttp(
    private val clientSource: suspend () -> AetherHttpClient,
    private val config: NetworkConfig,
    private val tokens: AuthTokenProvider,
) {
    @Serializable
    private data class ErrorBody(val code: String? = null)

    private val json = Json { ignoreUnknownKeys = true }

    fun url(path: String): String = config.url(path)

    /** Executes [request] with authorization; returns the successful response or throws [ApiException]. */
    suspend fun execute(request: HttpRequest): HttpResponse {
        val client = clientSource()
        var response = client.execute(request.authorized(tokens.token(forceRefresh = false)))
        if (response.code == UNAUTHORIZED) {
            response = client.execute(request.authorized(tokens.token(forceRefresh = true)))
        }
        if (response.isSuccessful) return response
        throw ApiException(response.code, errorCode(response), response.header("retry-after")?.toLongOrNull()?.times(MILLIS))
    }

    /** Like [execute] but maps 404 to null. */
    suspend fun executeOrNull(request: HttpRequest): HttpResponse? = try {
        execute(request)
    } catch (e: ApiException) {
        if (e.status == NOT_FOUND) null else throw e
    }

    private fun errorCode(response: HttpResponse): String? = try {
        json.decodeFromString(ErrorBody.serializer(), response.body.decodeToString()).code
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun HttpRequest.authorized(token: String) = HttpRequest(
        method = method,
        url = url,
        headers = headers + ("Authorization" to "Bearer $token"),
        body = body,
        contentType = contentType,
        category = category,
        maxResponseBytes = maxResponseBytes,
    )

    companion object {
        const val PROTOBUF = "application/x-protobuf"
        const val JSON = "application/json"
        private const val UNAUTHORIZED = 401
        private const val NOT_FOUND = 404
        private const val MILLIS = 1_000L
    }
}
