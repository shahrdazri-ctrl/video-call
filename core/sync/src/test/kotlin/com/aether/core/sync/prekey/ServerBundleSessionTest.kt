package com.aether.core.sync.prekey

import com.aether.core.crypto.identity.IdentityKeyPair
import com.aether.core.crypto.identity.PreKeyGenerator
import com.aether.core.crypto.pqxdh.Pqxdh
import com.aether.core.crypto.prekey.PreKeyUpload
import com.aether.core.proto.wire.OneTimePreKey
import com.aether.core.proto.wire.PqPreKey
import com.aether.core.proto.wire.PreKeyBundle
import com.aether.core.proto.wire.SignedPreKey
import com.google.protobuf.ByteString
import java.security.SecureRandom
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Known gap G1: the gateway stores the Ed25519 identity plus the separately published X25519 agreement half and its
 * binding signature. A bundle in that server format must yield a working PQXDH session, and a spliced agreement key
 * must be rejected before any key agreement happens.
 */
class ServerBundleSessionTest {
    private val random = SecureRandom()
    private val alice = IdentityKeyPair.generate(random)
    private val bob = IdentityKeyPair.generate(random)
    private val gen = PreKeyGenerator(random)
    private val spk = gen.signedPreKey(bob, 7, 0)
    private val opk = gen.oneTimePreKeys(40, 1).single()
    private val kpk = gen.kyberPreKey(bob, 9, 0, lastResort = false)

    /** Exactly what `GET /v1/keys/{user}/{device}` serves (backend/internal/auth FetchBundle). */
    private fun serverBundle(
        agreementKey: ByteArray = bob.publicKey.agreementKey,
        agreementSignature: ByteArray = PreKeyUpload.agreementSignature(bob),
    ) =
        PreKeyBundle.newBuilder()
            .setRegistrationId(4242)
            .setDeviceId(1)
            .setIdentityKey(ByteString.copyFrom(bob.publicKey.signingKey))
            .setIdentityAgreementKey(ByteString.copyFrom(agreementKey))
            .setIdentityAgreementSignature(ByteString.copyFrom(agreementSignature))
            .setSignedPrekey(
                SignedPreKey.newBuilder().setKeyId(spk.id).setPublicKey(ByteString.copyFrom(spk.keyPair.publicKey))
                    .setSignature(ByteString.copyFrom(spk.signature)),
            )
            .setOneTimePrekey(OneTimePreKey.newBuilder().setKeyId(opk.id).setPublicKey(ByteString.copyFrom(opk.keyPair.publicKey)))
            .setPqPrekey(
                PqPreKey.newBuilder().setKeyId(kpk.id).setPublicKey(ByteString.copyFrom(kpk.keyPair.publicKey))
                    .setSignature(ByteString.copyFrom(kpk.signature)),
            )
            .build()

    @Test
    fun `a bundle in the server format establishes a PQXDH session both sides agree on`() {
        val bundle = serverBundle().toSessionBundle()
        assertEquals(bob.publicKey, bundle.identityKey)
        assertEquals(4242, bundle.registrationId)

        val initiator = Pqxdh.initiate(alice, bundle, random)
        val responder = Pqxdh.respond(bob, initiator.header!!, spk, opk, kpk)
        assertArrayEquals(initiator.sharedSecret, responder.sharedSecret)
        assertArrayEquals(initiator.associatedData, responder.associatedData)
    }

    @Test
    fun `a spliced agreement key or missing PQ prekey is unusable`() {
        val mallory = IdentityKeyPair.generate(random)
        assertThrows<UnusablePreKeyBundleException> {
            serverBundle(agreementKey = mallory.publicKey.agreementKey).toSessionBundle()
        }
        assertThrows<UnusablePreKeyBundleException> {
            serverBundle(agreementSignature = PreKeyUpload.agreementSignature(mallory)).toSessionBundle()
        }
        assertThrows<UnusablePreKeyBundleException> { serverBundle(agreementKey = ByteArray(0)).toSessionBundle() }
        assertThrows<UnusablePreKeyBundleException> { serverBundle().toBuilder().clearPqPrekey().build().toSessionBundle() }
    }
}
