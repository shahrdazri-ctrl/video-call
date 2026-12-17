package com.aether.core.crypto.prekey

import com.aether.core.crypto.identity.IdentityKey
import com.aether.core.crypto.identity.KyberPreKeyRecord
import com.aether.core.crypto.identity.OneTimePreKeyRecord
import com.aether.core.crypto.identity.SignedPreKeyRecord

/** Server-side prekey inventory as reported by the key server. */
data class ServerPreKeyStatus(
    val oneTimePreKeyCount: Int,
    val kyberOneTimePreKeyCount: Int,
    /** Id of the signed prekey the server currently serves (null if none). */
    val signedPreKeyId: Int?,
)

/** Public half of a signed X25519 prekey. */
class SignedPreKeyPublic(val id: Int, val publicKey: ByteArray, val signature: ByteArray, val timestampMillis: Long)

class OneTimePreKeyPublic(val id: Int, val publicKey: ByteArray)

class KyberPreKeyPublic(val id: Int, val publicKey: ByteArray, val signature: ByteArray)

/** A batch of public prekey material to upload. Contains no private keys by construction. */
class PreKeyUpload(
    val identityKey: IdentityKey,
    val signedPreKey: SignedPreKeyPublic?,
    val oneTimePreKeys: List<OneTimePreKeyPublic>,
    val kyberPreKeys: List<KyberPreKeyPublic>,
    val lastResortKyberPreKey: KyberPreKeyPublic?,
) {
    val isEmpty: Boolean
        get() = signedPreKey == null && oneTimePreKeys.isEmpty() && kyberPreKeys.isEmpty() && lastResortKyberPreKey == null

    companion object {
        fun signed(r: SignedPreKeyRecord) = SignedPreKeyPublic(r.id, r.keyPair.publicKey.copyOf(), r.signature.copyOf(), r.timestampMillis)

        fun oneTime(r: OneTimePreKeyRecord) = OneTimePreKeyPublic(r.id, r.keyPair.publicKey.copyOf())

        fun kyber(r: KyberPreKeyRecord) = KyberPreKeyPublic(r.id, r.keyPair.publicKey.copyOf(), r.signature.copyOf())
    }
}

/** Implemented by the network layer (`:core:network`); injected so `:core:crypto` stays transport-agnostic. */
interface PreKeyServerApi {
    suspend fun getPreKeyStatus(): ServerPreKeyStatus

    suspend fun uploadPreKeys(upload: PreKeyUpload)
}
