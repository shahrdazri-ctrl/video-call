package com.aether.core.crypto.prekey

import com.aether.core.crypto.identity.IdentityKey
import com.aether.core.crypto.identity.IdentityKeyPair
import com.aether.core.crypto.identity.KeyEncoding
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

/**
 * A batch of public prekey material to upload. Contains no private keys by construction.
 *
 * [identityAgreementSignature] is the identity's Ed25519 signature over `0x05 ‖ identityKey.agreementKey`: the key
 * server stores only the 32-byte Ed25519 identity for authentication, so the X25519 half travels with this binding and
 * is served back in every prekey bundle (initiators verify it before PQXDH).
 */
class PreKeyUpload(
    val identityKey: IdentityKey,
    val signedPreKey: SignedPreKeyPublic?,
    val oneTimePreKeys: List<OneTimePreKeyPublic>,
    val kyberPreKeys: List<KyberPreKeyPublic>,
    val lastResortKyberPreKey: KyberPreKeyPublic?,
    val identityAgreementSignature: ByteArray? = null,
) {
    val isEmpty: Boolean
        get() = signedPreKey == null && oneTimePreKeys.isEmpty() && kyberPreKeys.isEmpty() && lastResortKyberPreKey == null

    companion object {
        fun signed(r: SignedPreKeyRecord) = SignedPreKeyPublic(r.id, r.keyPair.publicKey.copyOf(), r.signature.copyOf(), r.timestampMillis)

        fun oneTime(r: OneTimePreKeyRecord) = OneTimePreKeyPublic(r.id, r.keyPair.publicKey.copyOf())

        fun kyber(r: KyberPreKeyRecord) = KyberPreKeyPublic(r.id, r.keyPair.publicKey.copyOf(), r.signature.copyOf())

        /** Signs the identity's X25519 agreement key with its Ed25519 key (`0x05 ‖ agreement key`). */
        fun agreementSignature(identity: IdentityKeyPair): ByteArray =
            identity.sign(KeyEncoding.x25519(identity.publicKey.agreementKey))
    }
}

/** Implemented by the network layer (`:core:network`); injected so `:core:crypto` stays transport-agnostic. */
interface PreKeyServerApi {
    suspend fun getPreKeyStatus(): ServerPreKeyStatus

    suspend fun uploadPreKeys(upload: PreKeyUpload)
}
