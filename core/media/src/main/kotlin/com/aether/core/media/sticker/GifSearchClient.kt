package com.aether.core.media.sticker

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.media.storage.MediaWorkspace
import com.aether.core.media.transfer.MediaTransferApi
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Bound by `:app`: the privacy proxy that fronts a Tenor-v2-compatible GIF API. The proxy strips client IPs and
 * identifiers, injects the provider API key server-side and rewrites media URLs onto its own origin. `null` disables
 * GIF search entirely.
 */
fun interface GifProxyConfig {
    fun baseUrl(): String?
}

/**
 * GIF search drawer backend. Only talks to the configured proxy origin (any result whose media URL points elsewhere
 * is dropped, so the provider's CDN never sees the user's IP), uses the credential-free download client, and caches
 * previews by URL hash in the media cache.
 */
@Singleton
class GifSearchClient internal constructor(
    private val config: GifProxyConfig,
    private val client: () -> OkHttpClient,
    private val workspace: MediaWorkspace,
    private val dispatchers: AetherDispatchers,
) {
    @Inject
    constructor(config: GifProxyConfig, api: MediaTransferApi, workspace: MediaWorkspace, dispatchers: AetherDispatchers) :
        this(config, { api.downloadClient }, workspace, dispatchers)

    val isEnabled: Boolean get() = proxy() != null

    suspend fun search(query: String, pos: String? = null, locale: Locale = Locale.getDefault()): GifPage =
        page("search", pos, locale) { addQueryParameter("q", query.trim().take(MAX_QUERY)) }

    suspend fun featured(pos: String? = null, locale: Locale = Locale.getDefault()): GifPage = page("featured", pos, locale) {}

    /** Downloads (or returns the cached) preview file for [gif]. */
    suspend fun preview(gif: GifResult): File = fetch(gif.previewUrl, "gif")

    /** Downloads the media to send (MP4 loop or GIF) — sent onward through the normal E2EE media pipeline. */
    suspend fun download(gif: GifResult): File = fetch(gif.sendUrl, if (gif.sendMimeType == "video/mp4") "mp4" else "gif")

    private suspend fun page(path: String, pos: String?, locale: Locale, extra: HttpUrl.Builder.() -> Unit): GifPage {
        val base = proxy() ?: return GifPage(emptyList<GifResult>().toImmutableList(), null)
        val url = base.newBuilder()
            .addPathSegments("v2/$path")
            .addQueryParameter("limit", PAGE_SIZE.toString())
            .addQueryParameter("media_filter", "tinygif,gif,mp4")
            .addQueryParameter("contentfilter", "medium")
            .addQueryParameter("locale", locale.toLanguageTag().replace('-', '_'))
            .apply { if (pos != null) addQueryParameter("pos", pos) }
            .apply(extra)
            .build()
        val body = withContext(dispatchers.io) {
            client().newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("gif proxy HTTP ${response.code}")
                response.body.string()
            }
        }
        return parse(body, base.host)
    }

    private suspend fun fetch(url: String, ext: String): File = withContext(dispatchers.io) {
        val base = proxy() ?: throw IOException("gif search disabled")
        val target = url.toHttpUrlOrNull()?.takeIf { it.host == base.host && it.scheme == base.scheme }
            ?: throw IOException("off-proxy url")
        val file = File(workspace.gifCacheDir, "${sha256Hex(url)}.$ext")
        if (file.isFile && file.length() > 0) {
            file.setLastModified(System.currentTimeMillis())
            return@withContext file
        }
        val tmp = File(file.path + ".part")
        client().newCall(Request.Builder().url(target).get().build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("gif fetch HTTP ${response.code}")
            val body = response.body
            if (body.contentLength() > MAX_MEDIA_BYTES) throw IOException("gif too large")
            tmp.outputStream().use { out ->
                val copied = body.byteStream().copyTo(out)
                if (copied > MAX_MEDIA_BYTES) throw IOException("gif too large")
            }
        }
        if (!tmp.renameTo(file)) throw IOException("cache write failed")
        file
    }

    private fun proxy(): HttpUrl? = config.baseUrl()?.toHttpUrlOrNull()?.takeIf { it.scheme == "https" || it.host == LOCALHOST }

    internal companion object {
        const val PAGE_SIZE = 30
        private const val MAX_QUERY = 100
        const val MAX_MEDIA_BYTES = 15L * 1024 * 1024
        private const val LOCALHOST = "localhost"

        /** Parses a Tenor v2 response, keeping only results whose media live on [proxyHost]. */
        fun parse(json: String, proxyHost: String): GifPage = try {
            val root = JSONObject(json)
            val results = root.optJSONArray("results") ?: JSONArray()
            val items = (0 until results.length()).mapNotNull { i -> parseResult(results.getJSONObject(i), proxyHost) }
            GifPage(items.toImmutableList(), root.optString("next").takeIf { it.isNotEmpty() && it != "0" })
        } catch (e: JSONException) {
            throw IOException("malformed gif response", e)
        }

        private fun parseResult(o: JSONObject, proxyHost: String): GifResult? {
            val formats = o.optJSONObject("media_formats") ?: return null
            val preview = formats.optJSONObject("tinygif") ?: formats.optJSONObject("gif") ?: return null
            val (sendKey, mime) = when {
                formats.has("mp4") -> "mp4" to "video/mp4"
                else -> "gif" to "image/gif"
            }
            val send = formats.optJSONObject(sendKey) ?: return null
            val previewUrl = preview.optString("url")
            val sendUrl = send.optString("url")
            if (!onProxy(previewUrl, proxyHost) || !onProxy(sendUrl, proxyHost)) return null
            val dims = preview.optJSONArray("dims")
            return GifResult(
                id = o.optString("id"),
                description = o.optString("content_description"),
                previewUrl = previewUrl,
                previewWidth = dims?.optInt(0) ?: 0,
                previewHeight = dims?.optInt(1) ?: 0,
                sendUrl = sendUrl,
                sendMimeType = mime,
                sendBytes = send.optLong("size"),
            )
        }

        private fun onProxy(url: String, host: String): Boolean = url.toHttpUrlOrNull()?.host == host

        fun sha256Hex(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
