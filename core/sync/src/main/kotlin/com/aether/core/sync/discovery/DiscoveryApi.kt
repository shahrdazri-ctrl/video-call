package com.aether.core.sync.discovery

import com.aether.core.network.http.AuthenticatedHttp
import com.aether.core.network.http.HttpRequest
import com.aether.core.network.http.TrafficCategory
import java.io.IOException
import java.util.Base64
import javax.inject.Inject
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** One blinded address-book entry as sent to the gateway: its public bucket and blinded point. */
class DiscoveryQuery(val bucket: Int, val point: ByteArray)

/** A registered account in a requested bucket. */
class DiscoveryEntry(val bucket: Int, val tag: ByteArray, val userId: String)

class DiscoveryReply(val evaluated: List<ByteArray>, val entries: List<DiscoveryEntry>)

/** `POST /v1/discovery` (backend `internal/directory/discovery.go`). */
interface DiscoveryApi {
    suspend fun discover(queries: List<DiscoveryQuery>): DiscoveryReply

    companion object {
        /** The gateway's per-request limit. */
        const val MAX_BATCH = 500
    }
}

class HttpDiscoveryApi @Inject constructor(private val http: AuthenticatedHttp) : DiscoveryApi {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private class Item(val b: Int, val p: String)

    @Serializable
    private class Request(val items: List<Item>)

    @Serializable
    private class Entry(val b: Int, val t: String, val u: String)

    @Serializable
    private class Reply(val evaluated: List<String> = emptyList(), @SerialName("entries") val entries: List<Entry> = emptyList())

    override suspend fun discover(queries: List<DiscoveryQuery>): DiscoveryReply {
        require(queries.size in 1..DiscoveryApi.MAX_BATCH) { "1..${DiscoveryApi.MAX_BATCH} queries per request" }
        val body = Request(queries.map { Item(it.bucket, b64.encodeToString(it.point)) })
        val response = http.execute(
            HttpRequest(
                "POST",
                http.url(PATH),
                body = json.encodeToString(Request.serializer(), body).toByteArray(),
                contentType = AuthenticatedHttp.JSON,
                category = TrafficCategory.SYNC,
            ),
        )
        val reply = decode(response.body, Reply.serializer())
        if (reply.evaluated.size != queries.size) throw IOException("discovery reply does not match the request")
        return try {
            DiscoveryReply(
                evaluated = reply.evaluated.map(b64d::decode),
                entries = reply.entries.map { DiscoveryEntry(it.b, b64d.decode(it.t), it.u) },
            )
        } catch (e: IllegalArgumentException) {
            throw IOException("malformed discovery reply", e)
        }
    }

    private fun <T> decode(bytes: ByteArray, serializer: KSerializer<T>): T = try {
        json.decodeFromString(serializer, bytes.decodeToString())
    } catch (e: SerializationException) {
        throw IOException("malformed discovery reply", e)
    }

    private companion object {
        const val PATH = "v1/discovery"
        val b64: Base64.Encoder = Base64.getEncoder()
        val b64d: Base64.Decoder = Base64.getDecoder()
    }
}
