package com.aether.core.media.testing

import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.FakeClock
import com.aether.core.media.transfer.MediaTransferApi
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okio.Buffer

/**
 * In-process fake of `backend/internal/media` (tus 1.0 + signed ranged downloads) with the exact same rules:
 * one 64 KiB chunk per PATCH, mandatory `Upload-Checksum: sha256`, 409 on offset mismatch, 460 on digest mismatch.
 * Fault hooks simulate 2G drops: the connection dies before or after the server stores a chunk.
 */
class FakeMediaServer : Dispatcher() {
    class Upload(val id: String, val length: Long) {
        val data = Buffer()
        val received: Long get() = data.size
    }

    val server = MockWebServer()
    val uploads = ConcurrentHashMap<String, Upload>()
    val patchOffsets = CopyOnWriteArrayList<Long>()
    val rangeRequests = CopyOnWriteArrayList<String>()
    private val ids = UlidGenerator(FakeClock())

    /** Kill the connection *before* storing the PATCH whose chunk index equals this value (once). */
    @Volatile var dropBeforeStoringChunk: Int? = null

    /** Store the chunk, then kill the connection before the 204 reaches the client (once). */
    @Volatile var dropAfterStoringChunk: Int? = null

    /** Answer 460 for this many PATCHes regardless of content (simulated in-flight corruption). */
    val corruptNextPatches = AtomicInteger(0)

    fun start(): FakeMediaServer = apply {
        server.dispatcher = this
        server.start()
    }

    val baseUrl: String get() = server.url("/").toString().trimEnd('/')

    fun api(client: OkHttpClient = client()): MediaTransferApi = object : MediaTransferApi {
        override val baseUrl: String = this@FakeMediaServer.baseUrl
        override val authenticatedClient: OkHttpClient = client
        override val downloadClient: OkHttpClient = client
    }

    fun client(): OkHttpClient = OkHttpClient.Builder().retryOnConnectionFailure(false).readTimeout(5, TimeUnit.SECONDS).build()

    override fun close() = server.close()

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        return when {
            path == "/v1/media/uploads" && request.method == "POST" -> create(request)
            path.startsWith("/v1/media/uploads/") -> withUpload(request, path.removePrefix("/v1/media/uploads/"))
            path.endsWith("/url") && request.method == "POST" -> sign(path.removePrefix("/v1/media/").removeSuffix("/url"))
            path.startsWith("/v1/media/") && request.method == "GET" -> download(request, path.removePrefix("/v1/media/"))
            else -> error(404, "not_found")
        }
    }

    private fun create(request: RecordedRequest): MockResponse {
        if (request.headers["Tus-Resumable"] != "1.0.0") return error(412, "tus_version")
        val length = request.headers["Upload-Length"]?.toLongOrNull() ?: return error(400, "bad_length")
        val id = ids.next().toString()
        uploads[id] = Upload(id, length)
        return MockResponse.Builder().code(201).addHeader("Location", "/v1/media/uploads/$id").addHeader("Upload-Offset", "0").build()
    }

    private fun withUpload(request: RecordedRequest, id: String): MockResponse {
        if (request.headers["Tus-Resumable"] != "1.0.0") return error(412, "tus_version")
        // Like Go's net/http, HEAD responses never carry a body.
        val upload = uploads[id]
            ?: return if (request.method == "HEAD") MockResponse.Builder().code(404).build() else error(404, "not_found")
        return when (request.method) {
            "HEAD" -> MockResponse.Builder().code(200).offsetHeaders(upload).build()
            "DELETE" -> {
                uploads.remove(id)
                MockResponse.Builder().code(204).build()
            }
            "PATCH" -> patch(request, upload)
            else -> error(405, "method")
        }
    }

    @Suppress("ReturnCount", "CyclomaticComplexMethod")
    private fun patch(request: RecordedRequest, upload: Upload): MockResponse {
        val contentType = request.headers["Content-Type"]?.substringBefore(';')?.trim()
        if (contentType != "application/offset+octet-stream") return error(415, "content_type")
        val offset = request.headers["Upload-Offset"]?.toLongOrNull() ?: return error(400, "bad_offset")
        patchOffsets += offset
        if (offset != upload.received) {
            return MockResponse.Builder().code(409).offsetHeaders(upload).body("""{"code":"offset_mismatch"}""").build()
        }
        val checksum = request.headers["Upload-Checksum"]?.split(' ') ?: return error(400, "checksum_required")
        if (checksum.size != 2 || !checksum[0].equals("sha256", true)) return error(400, "checksum_required")
        val body = request.body?.toByteArray() ?: ByteArray(0)
        val expected = minOf(CHUNK.toLong(), upload.length - offset)
        if (body.size.toLong() != expected) return error(400, "chunk_size")
        val index = (offset / CHUNK).toInt()
        if (dropBeforeStoringChunk == index) {
            dropBeforeStoringChunk = null
            return MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(body)
        if (corruptNextPatches.getAndUpdate { if (it > 0) it - 1 else 0 } > 0 ||
            !MessageDigest.isEqual(digest, Base64.getDecoder().decode(checksum[1]))
        ) {
            return error(460, "checksum_mismatch")
        }
        upload.data.write(body)
        if (dropAfterStoringChunk == index) {
            dropAfterStoringChunk = null
            return MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
        }
        return MockResponse.Builder().code(204).offsetHeaders(upload).build()
    }

    private fun sign(id: String): MockResponse {
        val upload = uploads[id] ?: return error(404, "not_found")
        if (upload.received != upload.length) return error(409, "incomplete")
        // Go's encoding/json escapes '&' as \u0026.
        val url = "$baseUrl/v1/media/$id?exp=4102444800\\u0026sig=test"
        return MockResponse.Builder().code(200).body("""{"url":"$url","expires_at":4102444800}""").build()
    }

    private fun download(request: RecordedRequest, id: String): MockResponse {
        if (request.url.queryParameter("sig") != "test") return error(403, "bad_signature")
        val upload = uploads[id] ?: return error(404, "not_found")
        val all = upload.data.snapshot()
        val range = request.headers["Range"]
        if (range == null) return MockResponse.Builder().code(200).body(Buffer().write(all)).build()
        rangeRequests += range
        val (startText, endText) = range.removePrefix("bytes=").split('-')
        val start = startText.toLong()
        val end = if (endText.isEmpty()) all.size - 1L else minOf(endText.toLong(), all.size - 1L)
        if (start >= all.size) return MockResponse.Builder().code(416).build()
        val slice = all.substring(start.toInt(), end.toInt() + 1)
        return MockResponse.Builder().code(206)
            .addHeader("Content-Range", "bytes $start-$end/${all.size}")
            .body(Buffer().write(slice))
            .build()
    }

    private fun MockResponse.Builder.offsetHeaders(upload: Upload) = apply {
        addHeader("Tus-Resumable", "1.0.0")
        addHeader("Upload-Offset", upload.received.toString())
        addHeader("Upload-Length", upload.length.toString())
    }

    private fun error(status: Int, code: String) =
        MockResponse.Builder().code(status).body("""{"code":"$code","message":"$code"}""").build()

    companion object {
        const val CHUNK = 64 * 1024
    }
}
