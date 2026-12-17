package com.aether.core.crypto.identity

import com.aether.core.crypto.primitives.MlKem768
import com.aether.core.crypto.primitives.X25519
import java.security.SecureRandom

/** Generates and signs prekey material. IDs are 24-bit and wrap (Signal-compatible id space). */
class PreKeyGenerator(private val random: SecureRandom) {
    fun signedPreKey(identity: IdentityKeyPair, id: Int, nowMillis: Long): SignedPreKeyRecord {
        val kp = X25519.generateKeyPair(random)
        return SignedPreKeyRecord(id, kp, identity.sign(KeyEncoding.x25519(kp.publicKey)), nowMillis)
    }

    fun oneTimePreKeys(startId: Int, count: Int): List<OneTimePreKeyRecord> =
        (0 until count).map { OneTimePreKeyRecord(wrapId(startId + it), X25519.generateKeyPair(random)) }

    fun kyberPreKeys(identity: IdentityKeyPair, startId: Int, count: Int, nowMillis: Long): List<KyberPreKeyRecord> =
        (0 until count).map { kyberPreKey(identity, wrapId(startId + it), nowMillis, lastResort = false) }

    fun kyberPreKey(identity: IdentityKeyPair, id: Int, nowMillis: Long, lastResort: Boolean): KyberPreKeyRecord {
        val kp = MlKem768.generateKeyPair(random)
        return KyberPreKeyRecord(id, kp, identity.sign(KeyEncoding.mlKem768(kp.publicKey)), nowMillis, lastResort)
    }

    /** Signal-style registration id: random 14-bit value in 1..16380. */
    fun registrationId(): Int = random.nextInt(MAX_REGISTRATION_ID) + 1

    companion object {
        const val MAX_ID = 0xFFFFFF
        const val MAX_REGISTRATION_ID = 16380
        const val ONE_TIME_BATCH = 100

        /** Maps any int onto 1..MAX_ID (0 is reserved as "absent"). */
        fun wrapId(id: Int): Int = ((id - 1).mod(MAX_ID)) + 1
    }
}
