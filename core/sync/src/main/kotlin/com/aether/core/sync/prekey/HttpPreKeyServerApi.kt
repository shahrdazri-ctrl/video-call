package com.aether.core.sync.prekey

import com.aether.core.common.id.Ulid
import com.aether.core.crypto.identity.IdentityKey
import com.aether.core.crypto.prekey.KyberPreKeyPublic
import com.aether.core.crypto.prekey.PreKeyServerApi
import com.aether.core.crypto.prekey.PreKeyUpload
import com.aether.core.crypto.prekey.ServerPreKeyStatus
import com.aether.core.network.http.AuthenticatedHttp
import com.aether.core.network.http.HttpRequest
import com.aether.core.network.http.TrafficCategory
import com.aether.core.proto.wire.PqPreKey
import com.aether.core.proto.wire.PreKeyBundle
import com.aether.core.proto.wire.PreKeyBundles
import com.aether.core.proto.wire.oneTimePreKey
import com.aether.core.proto.wire.pqPreKey
import com.aether.core.proto.wire.preKeyUpload
import com.aether.core.proto.wire.signedPreKey
import com.google.protobuf.ByteString
import com.google.protobuf.InvalidProtocolBufferException
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Fetches recipients' published prekey bundles (consumes one one-time prekey per device on the server). */
interface PreKeyBundleSource {
    /** Bundles for every device of [user], or for one [deviceId]; empty if the user published none. */
    suspend fun fetchBundles(user: Ulid, deviceId: Int? = null): List<PreKeyBundle>
}

/**
 * [PreKeyServerApi] over the gateway's phase-009 key endpoints: `PUT /v1/keys` (protobuf `PreKeyUpload`, chunked to
 * the server's 200-keys-per-upload limit), `GET /v1/keys/count`, `GET /v1/keys/{user}/{device|*}`.
 *
 * The server identifies accounts by their 32-byte Ed25519 identity, so uploads carry `IdentityKey.signingKey`; the
 * X25519 half travels in `identity_agreement_key` with its Ed25519 binding signature (first request only) and comes
 * back in every bundle, see [toSessionBundle]. The
 * server does not report which signed prekey it serves; the id of the last successful upload is remembered so an
 * unchanged signed prekey is not re-sent on every replenish run (it is re-sent once per process start).
 */
class HttpPreKeyServerApi(private val http: AuthenticatedHttp) : PreKeyServerApi, PreKeyBundleSource {
    @Serializable
    private data class Counts(@SerialName("one_time") val oneTime: Int, @SerialName("pq") val pq: Int)

    private val json = Json { ignoreUnknownKeys = true }
    private val uploadedSignedPreKey = AtomicReference<Int?>(null)

    override suspend fun getPreKeyStatus(): ServerPreKeyStatus {
        val response = http.execute(HttpRequest.get(http.url(COUNT_PATH), category = TrafficCategory.SYNC))
        val counts = try {
            json.decodeFromString(Counts.serializer(), response.body.decodeToString())
        } catch (e: IllegalArgumentException) {
            throw IOException("malformed prekey count", e)
        }
        return ServerPreKeyStatus(counts.oneTime, counts.pq, uploadedSignedPreKey.get())
    }

    override suspend fun uploadPreKeys(upload: PreKeyUpload) {
        for (chunk in chunks(upload)) {
            http.execute(
                HttpRequest(
                    method = "PUT",
                    url = http.url(KEYS_PATH),
                    body = chunk,
                    contentType = AuthenticatedHttp.PROTOBUF,
                    category = TrafficCategory.SYNC,
                ),
            )
        }
        upload.signedPreKey?.let { uploadedSignedPreKey.set(it.id) }
    }

    override suspend fun fetchBundles(user: Ulid, deviceId: Int?): List<PreKeyBundle> {
        val path = "$KEYS_PATH/$user/${deviceId?.toString() ?: "*"}"
        val response = http.executeOrNull(HttpRequest.get(http.url(path), category = TrafficCategory.SYNC))
            ?: return emptyList()
        return try {
            if (deviceId == null) PreKeyBundles.parseFrom(response.body).bundlesList else listOf(PreKeyBundle.parseFrom(response.body))
        } catch (e: InvalidProtocolBufferException) {
            throw IOException("malformed prekey bundle", e)
        }
    }

    /** Splits [upload] so no request carries more than [MAX_KEYS_PER_UPLOAD] keys of either one-time kind. */
    internal fun chunks(upload: PreKeyUpload): List<ByteArray> {
        val identity = upload.identityKey.wireIdentity()
        val oneTime = upload.oneTimePreKeys.chunked(MAX_KEYS_PER_UPLOAD)
        val kyber = upload.kyberPreKeys.chunked(MAX_KEYS_PER_UPLOAD)
        val requests = maxOf(1, oneTime.size, kyber.size)
        return List(requests) { index ->
            preKeyUpload {
                identityKey = identity
                if (index == 0) {
                    upload.identityAgreementSignature?.let { signature ->
                        identityAgreementKey = ByteString.copyFrom(upload.identityKey.agreementKey)
                        identityAgreementSignature = ByteString.copyFrom(signature)
                    }
                    upload.signedPreKey?.let { spk ->
                        signedPrekey = signedPreKey {
                            keyId = spk.id
                            publicKey = ByteString.copyFrom(spk.publicKey)
                            signature = ByteString.copyFrom(spk.signature)
                            createdAt = spk.timestampMillis
                        }
                    }
                    upload.lastResortKyberPreKey?.let { lastResortPqPrekey = it.toWire(lastResort = true) }
                }
                oneTime.getOrNull(index)?.forEach { key ->
                    oneTimePrekeys += oneTimePreKey {
                        keyId = key.id
                        publicKey = ByteString.copyFrom(key.publicKey)
                    }
                }
                kyber.getOrNull(index)?.forEach { pqPrekeys += it.toWire(lastResort = false) }
            }.toByteArray()
        }
    }

    private fun KyberPreKeyPublic.toWire(lastResort: Boolean): PqPreKey = pqPreKey {
        keyId = id
        publicKey = ByteString.copyFrom(this@toWire.publicKey)
        signature = ByteString.copyFrom(this@toWire.signature)
        this.lastResort = lastResort
    }

    private fun IdentityKey.wireIdentity(): ByteString = ByteString.copyFrom(signingKey)

    companion object {
        const val KEYS_PATH = "/v1/keys"
        const val COUNT_PATH = "/v1/keys/count"
        const val MAX_KEYS_PER_UPLOAD = 200
    }
}
