package com.aether.core.network.preview

import com.aether.core.common.log.SafeLogger
import com.aether.core.network.http.ApiException
import com.aether.core.network.http.AuthenticatedHttp
import com.aether.core.network.http.HttpRequest
import com.aether.core.network.http.TrafficCategory
import com.aether.core.network.nqe.LinkPreviewMode
import com.aether.core.network.nqe.NetworkPolicy
import com.aether.core.network.nqe.NetworkProfile
import com.aether.core.proto.wire.LinkPreview as WireLinkPreview
import com.aether.core.proto.wire.linkPreview
import com.google.protobuf.ByteString
import java.io.IOException
import java.net.URLEncoder
import java.util.Base64
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** A privacy-proxied page preview (title/description/site plus an inline ThumbHash instead of the image). */
class LinkPreview(
    val url: String,
    val title: String?,
    val description: String?,
    val siteName: String?,
    /** ~25-byte ThumbHash of the Open Graph image; `null` when the page has none. */
    val thumbHash: ByteArray?,
    val imageWidth: Int,
    val imageHeight: Int,
) {
    /** The form embedded in an outgoing message (`Content.link_preview`), so recipients never fetch the page. */
    fun toWire(): WireLinkPreview {
        val source = this
        return linkPreview {
            url = source.url
            source.title?.let { title = it }
            source.description?.let { description = it }
            source.thumbHash?.let { thumbHash = ByteString.copyFrom(it) }
        }
    }
}

sealed interface LinkPreviewResult {
    data class Loaded(val preview: LinkPreview) : LinkPreviewResult

    /** SURVIVAL_2G: render the bare link chip; fetch only when the user taps it (`userInitiated = true`). */
    data object TapToLoad : LinkPreviewResult

    /** No preview: offline, unsupported destination, or the page could not be fetched. */
    data class Unavailable(val reason: Reason) : LinkPreviewResult

    enum class Reason { OFFLINE, INVALID_URL, NOT_A_PAGE, BLOCKED, UPSTREAM }
}

/**
 * Phase 076 — client for the backend's `GET /v1/preview` proxy. The phone never contacts the linked site; the
 * server fetches it anonymously and answers with < 15 KB of JSON. Obeys the profile's [LinkPreviewMode]:
 * nothing offline, tap-to-load on SURVIVAL_2G, automatic otherwise. Results are cached per URL in memory.
 */
class LinkPreviewClient(
    private val http: AuthenticatedHttp,
    private val profile: StateFlow<NetworkProfile>,
    private val cacheSize: Int = DEFAULT_CACHE_SIZE,
) {
    private val cache = object : LinkedHashMap<String, LinkPreview>(cacheSize, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LinkPreview>?) = size > cacheSize
    }

    /** Current mode, for UI that decides whether to show a placeholder card or a bare chip. */
    val mode: LinkPreviewMode get() = NetworkPolicy.of(profile.value).messaging.linkPreviews

    suspend fun preview(url: String, userInitiated: Boolean = false): LinkPreviewResult {
        val normalized = normalize(url) ?: return LinkPreviewResult.Unavailable(LinkPreviewResult.Reason.INVALID_URL)
        synchronized(cache) { cache[normalized] }?.let { return LinkPreviewResult.Loaded(it) }
        when (mode) {
            LinkPreviewMode.NONE -> return LinkPreviewResult.Unavailable(LinkPreviewResult.Reason.OFFLINE)
            LinkPreviewMode.ON_TAP -> if (!userInitiated) return LinkPreviewResult.TapToLoad
            LinkPreviewMode.AUTO_COMPACT, LinkPreviewMode.AUTO_RICH -> Unit
        }
        return fetch(normalized)
    }

    private suspend fun fetch(url: String): LinkPreviewResult {
        val request = HttpRequest.get(
            http.url("$PATH?url=${URLEncoder.encode(url, Charsets.UTF_8.name())}"),
            category = TrafficCategory.SYNC,
        )
        val response = try {
            http.execute(HttpRequest(request.method, request.url, category = request.category, maxResponseBytes = MAX_RESPONSE))
        } catch (e: ApiException) {
            return LinkPreviewResult.Unavailable(reasonOf(e))
        } catch (e: IOException) {
            SafeLogger.d(TAG) { "preview fetch failed: ${e.javaClass.simpleName}" }
            return LinkPreviewResult.Unavailable(LinkPreviewResult.Reason.UPSTREAM)
        }
        val body = try {
            json.decodeFromString(Body.serializer(), response.body.decodeToString())
        } catch (_: SerializationException) {
            return LinkPreviewResult.Unavailable(LinkPreviewResult.Reason.UPSTREAM)
        } catch (_: IllegalArgumentException) {
            return LinkPreviewResult.Unavailable(LinkPreviewResult.Reason.UPSTREAM)
        }
        val preview = LinkPreview(
            url = body.url.ifBlank { url },
            title = body.title?.takeIf { it.isNotBlank() },
            description = body.description?.takeIf { it.isNotBlank() },
            siteName = body.siteName?.takeIf { it.isNotBlank() },
            thumbHash = body.thumbHash?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }?.takeIf { it.isNotEmpty() },
            imageWidth = body.imageWidth,
            imageHeight = body.imageHeight,
        )
        synchronized(cache) { cache[url] = preview }
        return LinkPreviewResult.Loaded(preview)
    }

    private fun reasonOf(e: ApiException) = when (e.errorCode) {
        "BAD_URL" -> LinkPreviewResult.Reason.INVALID_URL
        "NOT_HTML" -> LinkPreviewResult.Reason.NOT_A_PAGE
        "BLOCKED_DESTINATION" -> LinkPreviewResult.Reason.BLOCKED
        else -> LinkPreviewResult.Reason.UPSTREAM
    }

    @Serializable
    private data class Body(
        val url: String = "",
        val title: String? = null,
        val description: String? = null,
        @SerialName("site_name") val siteName: String? = null,
        @SerialName("thumb_hash") val thumbHash: String? = null,
        @SerialName("image_width") val imageWidth: Int = 0,
        @SerialName("image_height") val imageHeight: Int = 0,
    )

    companion object {
        const val PATH = "/v1/preview"

        /** The server guarantees < 15 KB; anything bigger is refused rather than buffered. */
        const val MAX_RESPONSE = 16 * 1024
        private const val DEFAULT_CACHE_SIZE = 128
        private const val LOAD_FACTOR = 0.75f
        private const val MAX_URL = 2048
        private const val TAG = "LinkPreview"
        private val json = Json { ignoreUnknownKeys = true }

        /** http(s) only, fragment dropped (it never changes the fetched page), bounded length. */
        internal fun normalize(raw: String): String? {
            val trimmed = raw.trim().substringBefore('#')
            val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https" || uri.host.isNullOrEmpty() || uri.rawUserInfo != null) return null
            return trimmed.takeIf { it.length <= MAX_URL }
        }
    }
}
