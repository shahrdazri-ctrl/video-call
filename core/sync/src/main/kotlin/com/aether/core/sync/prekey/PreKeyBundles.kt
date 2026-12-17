package com.aether.core.sync.prekey

import com.aether.core.crypto.identity.IdentityKey
import com.aether.core.crypto.identity.KeyEncoding
import com.aether.core.crypto.pqxdh.PreKeyBundle as SessionBundle
import com.aether.core.crypto.primitives.Ed25519
import com.aether.core.crypto.primitives.MlKem768
import com.aether.core.crypto.primitives.X25519
import com.aether.core.proto.wire.PreKeyBundle as WireBundle
import java.io.IOException

/** A fetched bundle that cannot start a PQXDH session (malformed, unbound identity half, or no PQ prekey). */
class UnusablePreKeyBundleException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Converts a key-server bundle into the PQXDH input of `:core:crypto`.
 *
 * The server stores the 32-byte Ed25519 identity (it authenticates prekey signatures) plus the X25519 identity half
 * and its binding signature `Ed25519(identity, 0x05 ‖ agreement key)`. The binding is verified here, before the
 * 65-byte identity (`0x01 ‖ ed25519 ‖ x25519`) is assembled, so a server cannot splice another agreement key under a
 * genuine signing key; the prekey signatures are verified again by `PreKeyBundle.verifySignatures` during PQXDH.
 */
fun WireBundle.toSessionBundle(): SessionBundle {
    val signing = identityKey.toByteArray()
    val agreement = identityAgreementKey.toByteArray()
    if (signing.size != Ed25519.PUBLIC_KEY_BYTES) throw UnusablePreKeyBundleException("identity key must be 32 bytes")
    if (agreement.size != X25519.KEY_BYTES) throw UnusablePreKeyBundleException("account has not published its identity agreement key")
    if (!Ed25519.verify(signing, KeyEncoding.x25519(agreement), identityAgreementSignature.toByteArray())) {
        throw UnusablePreKeyBundleException("identity agreement key is not bound to the identity key")
    }
    if (!hasSignedPrekey()) throw UnusablePreKeyBundleException("bundle has no signed prekey")
    if (!hasPqPrekey() || pqPrekey.publicKey.size() != MlKem768.PUBLIC_KEY_BYTES) {
        throw UnusablePreKeyBundleException("bundle has no ML-KEM-768 prekey")
    }
    val oneTime = oneTimePrekey.takeIf { hasOneTimePrekey() }
    return try {
        SessionBundle(
            registrationId = registrationId,
            deviceId = deviceId,
            identityKey = IdentityKey(signing, agreement),
            signedPreKeyId = signedPrekey.keyId,
            signedPreKey = signedPrekey.publicKey.toByteArray(),
            signedPreKeySignature = signedPrekey.signature.toByteArray(),
            oneTimePreKeyId = oneTime?.keyId,
            oneTimePreKey = oneTime?.publicKey?.toByteArray(),
            kyberPreKeyId = pqPrekey.keyId,
            kyberPreKey = pqPrekey.publicKey.toByteArray(),
            kyberPreKeySignature = pqPrekey.signature.toByteArray(),
        )
    } catch (e: IllegalArgumentException) {
        throw UnusablePreKeyBundleException("malformed prekey bundle", e)
    }
}
