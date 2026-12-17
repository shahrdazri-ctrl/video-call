package com.aether.core.crypto.pqxdh

import com.aether.core.common.ConstantTime
import com.aether.core.crypto.InvalidKeyException
import com.aether.core.crypto.InvalidPreKeyException
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.identity.IdentityKey
import com.aether.core.crypto.identity.IdentityKeyPair
import com.aether.core.crypto.identity.KyberPreKeyRecord
import com.aether.core.crypto.identity.OneTimePreKeyRecord
import com.aether.core.crypto.identity.SignedPreKeyRecord
import com.aether.core.crypto.primitives.Hkdf
import com.aether.core.crypto.primitives.MlKem768
import com.aether.core.crypto.primitives.X25519
import com.aether.core.crypto.primitives.wipeAll
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import java.io.ByteArrayOutputStream
import java.security.SecureRandom

/**
 * What the initiator sends alongside its first ratchet message so the (possibly offline) responder
 * can derive the same secret: IK_A, EK_A, the ids of the prekeys used and the ML-KEM ciphertext.
 */
class PqxdhHeader(
    val identityKey: IdentityKey,
    val ephemeralKey: ByteArray,
    val signedPreKeyId: Int,
    val oneTimePreKeyId: Int?,
    val kyberPreKeyId: Int,
    val kyberCiphertext: ByteArray,
) {
    fun serialize(): ByteArray = ByteWriter().raw(identityKey.serialize()).raw(ephemeralKey).int(signedPreKeyId)
        .bool(oneTimePreKeyId != null).int(oneTimePreKeyId ?: 0).int(kyberPreKeyId).raw(kyberCiphertext).toByteArray()

    companion object {
        fun read(r: ByteReader): PqxdhHeader {
            val ik = IdentityKey.deserialize(r.raw(IdentityKey.SERIALIZED_BYTES))
            val ek = r.raw(X25519.KEY_BYTES)
            val spk = r.int()
            val hasOpk = r.bool()
            val opk = r.int()
            val kyberId = r.int()
            val ct = r.raw(MlKem768.CIPHERTEXT_BYTES)
            if (hasOpk && opk == 0) throw MalformedDataException("invalid one-time prekey id")
            return PqxdhHeader(ik, ek, spk, if (hasOpk) opk else null, kyberId, ct)
        }
    }
}

/** Output of the PQXDH handshake on either side. [sharedSecret] must be wiped once the ratchet is seeded. */
class PqxdhResult(
    val sharedSecret: ByteArray,
    val associatedData: ByteArray,
    /** Initiator only: the header to send. */
    val header: PqxdhHeader?,
) {
    override fun toString(): String = "PqxdhResult(sk=[REDACTED], ad=${associatedData.size}B)"
}

/**
 * Phase 044 — PQXDH (Signal PQXDH spec rev. 3) over X25519 + ML-KEM-768 + HKDF-SHA256:
 *
 *  DH1 = DH(IK_A, SPK_B), DH2 = DH(EK_A, IK_B), DH3 = DH(EK_A, SPK_B), DH4 = DH(EK_A, OPK_B) (if present)
 *  (CT, SS) = ENCAPS(PQPK_B)
 *  SK = HKDF(salt = 0^32, ikm = 0xFF^32 || DH1 || DH2 || DH3 [|| DH4] || SS, info = [INFO], L = 32)
 *  AD = Encode(IK_A) || Encode(IK_B)
 */
object Pqxdh {
    const val INFO = "Aether_PQXDH_CURVE25519_SHA-256_ML-KEM-768"
    private val F = ByteArray(32) { 0xFF.toByte() }
    private val SALT = ByteArray(32)

    /** Initiator side. Verifies the bundle signatures first (throws [com.aether.core.crypto.InvalidSignatureException]). */
    fun initiate(local: IdentityKeyPair, bundle: PreKeyBundle, random: SecureRandom = SecureRandom()): PqxdhResult {
        bundle.verifySignatures()
        val ephemeral = X25519.generateKeyPair(random)
        val dh1 = local.agree(bundle.signedPreKey)
        val dh2 = X25519.agree(ephemeral.privateKey, bundle.identityKey.agreementKey)
        val dh3 = X25519.agree(ephemeral.privateKey, bundle.signedPreKey)
        val dh4 = bundle.oneTimePreKey?.let { X25519.agree(ephemeral.privateKey, it) }
        val kem = MlKem768.encapsulate(bundle.kyberPreKey, random)
        val sk = kdf(dh1, dh2, dh3, dh4, kem.sharedSecret)
        wipeAll(dh1, dh2, dh3, dh4, kem.sharedSecret)
        ephemeral.destroy()
        val header = PqxdhHeader(
            identityKey = local.publicKey,
            ephemeralKey = ephemeral.publicKey,
            signedPreKeyId = bundle.signedPreKeyId,
            oneTimePreKeyId = bundle.oneTimePreKeyId,
            kyberPreKeyId = bundle.kyberPreKeyId,
            kyberCiphertext = kem.ciphertext,
        )
        return PqxdhResult(sk, associatedData(local.publicKey, bundle.identityKey), header)
    }

    /**
     * Responder side, given the private prekeys the header references (looked up by the caller, who
     * deletes the consumed one-time keys only after the first message decrypts successfully).
     */
    fun respond(
        local: IdentityKeyPair,
        header: PqxdhHeader,
        signedPreKey: SignedPreKeyRecord,
        oneTimePreKey: OneTimePreKeyRecord?,
        kyberPreKey: KyberPreKeyRecord,
    ): PqxdhResult {
        if (signedPreKey.id != header.signedPreKeyId || kyberPreKey.id != header.kyberPreKeyId) {
            throw InvalidPreKeyException("prekey id mismatch")
        }
        if (header.oneTimePreKeyId != oneTimePreKey?.id) throw InvalidPreKeyException("one-time prekey mismatch")
        if (ConstantTime.equals(header.identityKey.serialize(), local.publicKey.serialize())) {
            throw InvalidKeyException("initiator identity equals responder identity")
        }
        val dh1 = X25519.agree(signedPreKey.keyPair.privateKey, header.identityKey.agreementKey)
        val dh2 = local.agree(header.ephemeralKey)
        val dh3 = X25519.agree(signedPreKey.keyPair.privateKey, header.ephemeralKey)
        val dh4 = oneTimePreKey?.let { X25519.agree(it.keyPair.privateKey, header.ephemeralKey) }
        val ss = MlKem768.decapsulate(kyberPreKey.keyPair.privateKey, header.kyberCiphertext)
        val sk = kdf(dh1, dh2, dh3, dh4, ss)
        wipeAll(dh1, dh2, dh3, dh4, ss)
        return PqxdhResult(sk, associatedData(header.identityKey, local.publicKey), null)
    }

    fun associatedData(initiator: IdentityKey, responder: IdentityKey): ByteArray = initiator.serialize() + responder.serialize()

    private fun kdf(dh1: ByteArray, dh2: ByteArray, dh3: ByteArray, dh4: ByteArray?, ss: ByteArray): ByteArray {
        val km = ByteArrayOutputStream(F.size + 32 * 5).apply {
            write(F)
            write(dh1)
            write(dh2)
            write(dh3)
            dh4?.let(::write)
            write(ss)
        }.toByteArray()
        return Hkdf.derive(km, SALT, INFO, 32).also { wipeAll(km) }
    }
}
