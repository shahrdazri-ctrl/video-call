package com.aether.core.crypto.ratchet

import com.aether.core.common.ConstantTime
import com.aether.core.crypto.DuplicateMessageException
import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.NoSessionException
import com.aether.core.crypto.primitives.AesGcm
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.Hkdf
import com.aether.core.crypto.primitives.HmacSha256
import com.aether.core.crypto.primitives.X25519
import com.aether.core.crypto.primitives.X25519KeyPair
import com.aether.core.crypto.primitives.wipeAll
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import java.security.SecureRandom

/** Plain ratchet header: DH ratchet public key, previous chain length, message number. */
internal class RatchetHeader(val dh: ByteArray, val pn: Int, val n: Int) {
    fun serialize(): ByteArray = ByteWriter(HEADER_BYTES).raw(dh).int(pn).int(n).toByteArray()

    companion object {
        const val HEADER_BYTES = X25519.KEY_BYTES + 8

        fun parse(bytes: ByteArray): RatchetHeader = ByteReader(bytes).run {
            RatchetHeader(raw(X25519.KEY_BYTES), int(), int()).also {
                expectEnd()
                if (it.pn < 0 || it.n < 0) throw InvalidMessageException("negative counter")
            }
        }
    }
}

/** Result of a ratchet operation: the successor state (persist it atomically) and the output. */
class RatchetResult(val state: RatchetState, val output: ByteArray) {
    override fun toString(): String = "RatchetResult($state, output=${output.size}B)"
}

/**
 * Phase 045 — Signal Double Ratchet, both the plain and the header-encryption variant.
 *
 * KDF_RK = HKDF-SHA256(salt = RK, ikm = DH output) → RK' || CK [|| NHK]
 * KDF_CK = (HMAC(CK, 0x02), HMAC(CK, 0x01)) → (CK', MK)
 * ENCRYPT(MK) = AES-256-GCM with key/nonce from HKDF(MK); AD = session AD || wire prefix || header bytes.
 * HENCRYPT(HK) = AES-256-GCM with a random 96-bit nonce over the 40-byte header.
 *
 * Wire format: `version(1) || mode(1) || header (40 bytes plain | 68 bytes encrypted) || ciphertext||tag`.
 * Out-of-order delivery is supported through a skipped-message-key cache bounded to [MAX_SKIP] keys per
 * gap and [MAX_SKIPPED_TOTAL] keys overall (oldest evicted first).
 */
class DoubleRatchet(private val random: SecureRandom = CryptoRandom.secure) {

    fun initAlice(sharedSecret: ByteArray, bobRatchetKey: ByteArray): RatchetState {
        val dhs = X25519.generateKeyPair(random)
        val (rk, cks) = kdfRk(sharedSecret, X25519.agree(dhs.privateKey, bobRatchetKey), withHeaderKey = false)
        return RatchetState(false, dhs, bobRatchetKey.copyOf(), rk, cks, null, 0, 0, 0, null, null, null, null)
    }

    fun initBob(sharedSecret: ByteArray, bobRatchetKeyPair: X25519KeyPair): RatchetState = RatchetState(
        false, X25519KeyPair(bobRatchetKeyPair.privateKey.copyOf(), bobRatchetKeyPair.publicKey.copyOf()),
        null, sharedSecret.copyOf(), null, null, 0, 0, 0, null, null, null, null,
    )

    fun initAliceHE(sharedSecret: ByteArray, bobRatchetKey: ByteArray, sharedHka: ByteArray, sharedNhkb: ByteArray): RatchetState {
        val dhs = X25519.generateKeyPair(random)
        val parts = kdfRk(sharedSecret, X25519.agree(dhs.privateKey, bobRatchetKey), withHeaderKey = true)
        return RatchetState(
            true, dhs, bobRatchetKey.copyOf(), parts[0], parts[1], null, 0, 0, 0,
            hks = sharedHka.copyOf(), hkr = null, nhks = parts[2], nhkr = sharedNhkb.copyOf(),
        )
    }

    fun initBobHE(sharedSecret: ByteArray, bobRatchetKeyPair: X25519KeyPair, sharedHka: ByteArray, sharedNhkb: ByteArray): RatchetState =
        RatchetState(
            true, X25519KeyPair(bobRatchetKeyPair.privateKey.copyOf(), bobRatchetKeyPair.publicKey.copyOf()),
            null, sharedSecret.copyOf(), null, null, 0, 0, 0,
            hks = null, hkr = null, nhks = sharedNhkb.copyOf(), nhkr = sharedHka.copyOf(),
        )

    /** Encrypts [plaintext]; the input state is left untouched. */
    fun encrypt(state: RatchetState, plaintext: ByteArray, associatedData: ByteArray): RatchetResult {
        val s = state.copy()
        val cks = s.cks ?: throw NoSessionException("sending chain not initialised (await first reply)")
        val (nextCk, mk) = kdfCk(cks)
        wipeAll(cks)
        s.cks = nextCk
        val header = RatchetHeader(s.dhs.publicKey, s.pn, s.ns)
        s.ns += 1
        val prefix = byteArrayOf(VERSION, if (s.headerEncryption) MODE_HE else MODE_PLAIN)
        val headerBytes = if (s.headerEncryption) {
            hencrypt(checkNotNull(s.hks) { "header key missing" }, header.serialize())
        } else {
            header.serialize()
        }
        val body = messageEncrypt(mk, plaintext, associatedData + prefix + headerBytes)
        wipeAll(mk)
        return RatchetResult(s, prefix + headerBytes + body)
    }

    /**
     * Decrypts [message]. On any failure an exception is thrown and the caller keeps its old state.
     * @throws InvalidMessageException on authentication failure / malformed input / too many skipped keys.
     * @throws DuplicateMessageException if the message key was already used.
     */
    fun decrypt(state: RatchetState, message: ByteArray, associatedData: ByteArray): RatchetResult {
        if (message.size < 2 || message[0] != VERSION) throw InvalidMessageException("unknown ratchet message version")
        val he = when (message[1]) {
            MODE_PLAIN -> false
            MODE_HE -> true
            else -> throw InvalidMessageException("unknown ratchet mode")
        }
        if (he != state.headerEncryption) throw InvalidMessageException("ratchet mode mismatch")
        val headerLen = if (he) ENCRYPTED_HEADER_BYTES else RatchetHeader.HEADER_BYTES
        if (message.size < 2 + headerLen + AES_TAG) throw InvalidMessageException("ratchet message too short")
        val headerBytes = message.copyOfRange(2, 2 + headerLen)
        val body = message.copyOfRange(2 + headerLen, message.size)
        val ad = associatedData + message.copyOfRange(0, 2) + headerBytes
        val s = state.copy()
        val plaintext = if (he) decryptHe(s, headerBytes, body, ad) else decryptPlain(s, headerBytes, body, ad)
        return RatchetResult(s, plaintext)
    }

    private fun decryptPlain(s: RatchetState, headerBytes: ByteArray, body: ByteArray, ad: ByteArray): ByteArray {
        val header = RatchetHeader.parse(headerBytes)
        s.skipped.remove(SkippedKey.key(header.dh, header.n))?.let { return consume(it.messageKey, body, ad) }
        val dhr = s.dhr
        if (dhr == null || !ConstantTime.equals(header.dh, dhr)) {
            skipMessageKeys(s, header.pn)
            dhRatchet(s, header)
        } else if (header.n < s.nr) {
            throw DuplicateMessageException(header.n)
        }
        skipMessageKeys(s, header.n)
        return consume(nextReceivingKey(s), body, ad)
    }

    private fun decryptHe(s: RatchetState, encHeader: ByteArray, body: ByteArray, ad: ByteArray): ByteArray {
        val chainIds = s.skipped.values.map { it.chainId }.distinctBy { it.contentHashCode() }
        for (hk in chainIds) {
            val header = hdecrypt(hk, encHeader) ?: continue
            s.skipped.remove(SkippedKey.key(hk, header.n))?.let { return consume(it.messageKey, body, ad) }
        }
        val currentHeader = s.hkr?.let { hdecrypt(it, encHeader) }
        val header: RatchetHeader
        if (currentHeader != null) {
            header = currentHeader
            if (header.n < s.nr) throw DuplicateMessageException(header.n)
        } else {
            header = s.nhkr?.let { hdecrypt(it, encHeader) } ?: throw InvalidMessageException("header authentication failed")
            skipMessageKeys(s, header.pn)
            dhRatchet(s, header)
        }
        skipMessageKeys(s, header.n)
        return consume(nextReceivingKey(s), body, ad)
    }

    private fun nextReceivingKey(s: RatchetState): ByteArray {
        val ckr = s.ckr ?: throw InvalidMessageException("receiving chain not initialised")
        val (next, mk) = kdfCk(ckr)
        wipeAll(ckr)
        s.ckr = next
        s.nr += 1
        return mk
    }

    private fun consume(mk: ByteArray, body: ByteArray, ad: ByteArray): ByteArray = try {
        messageDecrypt(mk, body, ad)
    } finally {
        wipeAll(mk)
    }

    private fun skipMessageKeys(s: RatchetState, until: Int) {
        if (until - s.nr > MAX_SKIP) throw InvalidMessageException("too many skipped messages")
        val ckr = s.ckr ?: return
        val chainId = (if (s.headerEncryption) s.hkr else s.dhr) ?: return
        var ck = ckr
        while (s.nr < until) {
            val (next, mk) = kdfCk(ck)
            wipeAll(ck)
            ck = next
            val entry = SkippedKey(chainId.copyOf(), s.nr, mk)
            s.skipped[entry.mapKey] = entry
            s.nr += 1
        }
        s.ckr = ck
        while (s.skipped.size > MAX_SKIPPED_TOTAL) {
            val oldest = s.skipped.keys.first()
            s.skipped.remove(oldest)?.let { wipeAll(it.messageKey) }
        }
    }

    private fun dhRatchet(s: RatchetState, header: RatchetHeader) {
        s.pn = s.ns
        s.ns = 0
        s.nr = 0
        s.dhr = header.dh.copyOf()
        if (s.headerEncryption) {
            s.hks = s.nhks
            s.hkr = s.nhkr
        }
        val recv = kdfRk(s.rk, X25519.agree(s.dhs.privateKey, header.dh), s.headerEncryption)
        wipeAll(s.rk, s.ckr)
        s.rk = recv[0]
        s.ckr = recv[1]
        if (s.headerEncryption) s.nhkr = recv[2]
        s.dhs.destroy()
        s.dhs = X25519.generateKeyPair(random)
        val send = kdfRk(s.rk, X25519.agree(s.dhs.privateKey, header.dh), s.headerEncryption)
        wipeAll(s.rk, s.cks)
        s.rk = send[0]
        s.cks = send[1]
        if (s.headerEncryption) s.nhks = send[2]
    }

    private fun kdfRk(rk: ByteArray, dhOut: ByteArray, withHeaderKey: Boolean): List<ByteArray> {
        val parts = if (withHeaderKey) {
            Hkdf.deriveSplit(dhOut, rk, INFO_ROOT, 32, 32, 32)
        } else {
            Hkdf.deriveSplit(dhOut, rk, INFO_ROOT, 32, 32)
        }
        wipeAll(dhOut)
        return parts
    }

    private fun kdfCk(ck: ByteArray): Pair<ByteArray, ByteArray> = HmacSha256.mac(ck, CK_CONST) to HmacSha256.mac(ck, MK_CONST)

    private fun messageEncrypt(mk: ByteArray, plaintext: ByteArray, ad: ByteArray): ByteArray {
        val (key, nonce) = Hkdf.deriveSplit(mk, null, INFO_MESSAGE, 32, 12)
        return AesGcm.encrypt(key, nonce, plaintext, ad).also { wipeAll(key) }
    }

    private fun messageDecrypt(mk: ByteArray, ciphertext: ByteArray, ad: ByteArray): ByteArray {
        val (key, nonce) = Hkdf.deriveSplit(mk, null, INFO_MESSAGE, 32, 12)
        return try {
            AesGcm.decrypt(key, nonce, ciphertext, ad)
        } finally {
            wipeAll(key)
        }
    }

    private fun hencrypt(hk: ByteArray, header: ByteArray): ByteArray = AesGcm.seal(hk, header, HEADER_AD, random)

    private fun hdecrypt(hk: ByteArray, encHeader: ByteArray): RatchetHeader? = try {
        RatchetHeader.parse(AesGcm.open(hk, encHeader, HEADER_AD))
    } catch (expected: InvalidMessageException) {
        null
    }

    companion object {
        const val MAX_SKIP = 2000
        const val MAX_SKIPPED_TOTAL = 2000
        const val VERSION: Byte = 0x31
        const val MODE_PLAIN: Byte = 0
        const val MODE_HE: Byte = 1
        const val ENCRYPTED_HEADER_BYTES = 12 + RatchetHeader.HEADER_BYTES + 16
        private const val AES_TAG = 16
        private const val INFO_ROOT = "Aether_Ratchet_RootChain"
        private const val INFO_MESSAGE = "Aether_Ratchet_MessageKeys"
        private val HEADER_AD = "Aether_Ratchet_Header".toByteArray()
        private val MK_CONST = byteArrayOf(0x01)
        private val CK_CONST = byteArrayOf(0x02)
    }
}
