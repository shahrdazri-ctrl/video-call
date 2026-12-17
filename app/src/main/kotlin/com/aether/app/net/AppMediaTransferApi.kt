package com.aether.app.net

import com.aether.core.media.transfer.MediaTransferApi
import com.aether.core.network.http.AetherHttpStack
import com.aether.core.network.http.NetworkConfig
import com.aether.core.network.relay.AuthTokenProvider
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

/**
 * Media transfer clients for `:core:media` (tus uploads, ranged downloads). Both share the pinned OkHttp stack of
 * `:core:network`; only [authenticatedClient] carries the device bearer token, and it never follows redirects off the
 * gateway (signed media URLs are fetched with [downloadClient], which has no credentials).
 */
@Singleton
class AppMediaTransferApi @Inject constructor(
    config: NetworkConfig,
    stack: AetherHttpStack,
    tokens: AuthTokenProvider,
) : MediaTransferApi {
    override val baseUrl: String = config.apiBaseUrl.trimEnd('/')

    override val authenticatedClient: OkHttpClient = stack.okHttp.newBuilder()
        .addInterceptor(BearerTokenInterceptor(tokens, config.apiHost))
        .authenticator(BearerTokenRefresher(tokens, config.apiHost))
        .followRedirects(false)
        .build()

    override val downloadClient: OkHttpClient = stack.okHttp
}

/**
 * Adds `Authorization: Bearer` to requests for the gateway host only. OkHttp runs interceptors on its dispatcher
 * threads (never Main), so resolving the cached token synchronously is safe; a refresh happens at most once per 401.
 */
internal class BearerTokenInterceptor(private val tokens: AuthTokenProvider, private val gatewayHost: String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != gatewayHost || request.header(AUTHORIZATION) != null) return chain.proceed(request)
        val token = runBlocking { tokens.token(forceRefresh = false) }
        return chain.proceed(request.newBuilder().header(AUTHORIZATION, "Bearer $token").build())
    }
}

/** Retries a gateway request once with a freshly minted token after a 401. */
internal class BearerTokenRefresher(private val tokens: AuthTokenProvider, private val gatewayHost: String) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        if (response.request.url.host != gatewayHost || response.priorResponse != null) return null
        val token = runBlocking { tokens.token(forceRefresh = true) }
        return response.request.newBuilder().header(AUTHORIZATION, "Bearer $token").build()
    }
}

private const val AUTHORIZATION = "Authorization"
