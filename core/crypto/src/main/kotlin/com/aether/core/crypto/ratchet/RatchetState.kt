package com.aether.core.crypto.ratchet

import com.aether.core.common.toHex
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.primitives.X25519
import com.aether.core.crypto.primitives.X25519KeyPair
import com.aether.core.crypto.primitives.wipeAll
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter

/** A cached key for a message that has not arrived yet. [chainId] is DHr (plain) or HKr (header-encrypted). */
internal class SkippedKey(val chainId: ByteArray, val counter: Int, val messageKey: ByteArray) {
    val mapKey: String get() = key(chainId, counter)

    companion object {
        fun key(chainId: ByteArray, counter: Int) = "${chainId.toHex()}:$counter"
    }
}

/**
 * Complete Double Ratchet state (Signal spec §3.2 / §4.2 for the header-encrypted variant).
 * Instances are treated as immutable by [DoubleRatchet]: every operation works on a deep [copy] and
 * returns the successor, so a failed decryption never corrupts the stored state and persistence is
 * a single atomic blob write of [serialize].
 */
class RatchetState internal constructor(
    val headerEncryption: Boolean,
    internal var dhs: X25519KeyPair,
    internal var dhr: ByteArray?,
    internal var rk: ByteArray,
    internal var cks: ByteArray?,
    internal var ckr: ByteArray?,
    internal var ns: Int,
    internal var nr: Int,
    internal var pn: Int,
    internal var hks: ByteArray?,
    internal var hkr: ByteArray?,
    internal var nhks: ByteArray?,
    internal var nhkr: ByteArray?,
    internal val skipped: LinkedHashMap<String, SkippedKey> = LinkedHashMap(),
) {
    val sendingCounter: Int get() = ns
    val receivingCounter: Int get() = nr
    val previousCounter: Int get() = pn
    val skippedKeyCount: Int get() = skipped.size
    val canSend: Boolean get() = cks != null

    /** Our current ratchet public key (changes on every DH ratchet step). */
    val localRatchetKey: ByteArray get() = dhs.publicKey.copyOf()

    fun copy(): RatchetState = RatchetState(
        headerEncryption = headerEncryption,
        dhs = X25519KeyPair(dhs.privateKey.copyOf(), dhs.publicKey.copyOf()),
        dhr = dhr?.copyOf(),
        rk = rk.copyOf(),
        cks = cks?.copyOf(),
        ckr = ckr?.copyOf(),
        ns = ns,
        nr = nr,
        pn = pn,
        hks = hks?.copyOf(),
        hkr = hkr?.copyOf(),
        nhks = nhks?.copyOf(),
        nhkr = nhkr?.copyOf(),
        skipped = LinkedHashMap<String, SkippedKey>().also { map ->
            skipped.forEach { (k, v) -> map[k] = SkippedKey(v.chainId.copyOf(), v.counter, v.messageKey.copyOf()) }
        },
    )

    fun serialize(): ByteArray {
        val w = ByteWriter(512 + skipped.size * 80)
            .byte(VERSION).bool(headerEncryption)
            .raw(dhs.privateKey).raw(dhs.publicKey)
            .nullableBytes(dhr).raw(rk).nullableBytes(cks).nullableBytes(ckr)
            .int(ns).int(nr).int(pn)
            .nullableBytes(hks).nullableBytes(hkr).nullableBytes(nhks).nullableBytes(nhkr)
            .int(skipped.size)
        skipped.values.forEach { w.raw(it.chainId).int(it.counter).raw(it.messageKey) }
        return w.toByteArray()
    }

    /** Zeroizes all key material held by this state. */
    fun destroy() {
        dhs.destroy()
        wipeAll(rk, cks, ckr, hks, hkr, nhks, nhkr)
        skipped.values.forEach { wipeAll(it.messageKey) }
        skipped.clear()
    }

    override fun toString(): String = "RatchetState(he=$headerEncryption, ns=$ns, nr=$nr, pn=$pn, skipped=${skipped.size})"

    companion object {
        private const val VERSION = 1
        private const val KEY = 32

        fun deserialize(bytes: ByteArray): RatchetState {
            val r = ByteReader(bytes)
            if (r.byte() != VERSION) throw MalformedDataException("ratchet state version")
            val he = r.bool()
            val state = RatchetState(
                headerEncryption = he,
                dhs = X25519KeyPair(r.raw(X25519.KEY_BYTES), r.raw(X25519.KEY_BYTES)),
                dhr = r.nullableBytes(KEY),
                rk = r.raw(KEY),
                cks = r.nullableBytes(KEY),
                ckr = r.nullableBytes(KEY),
                ns = r.int(),
                nr = r.int(),
                pn = r.int(),
                hks = r.nullableBytes(KEY),
                hkr = r.nullableBytes(KEY),
                nhks = r.nullableBytes(KEY),
                nhkr = r.nullableBytes(KEY),
            )
            val count = r.int()
            if (count < 0 || count > DoubleRatchet.MAX_SKIPPED_TOTAL) throw MalformedDataException("skipped key count")
            repeat(count) {
                val key = SkippedKey(r.raw(KEY), r.int(), r.raw(KEY))
                state.skipped[key.mapKey] = key
            }
            r.expectEnd()
            return state
        }
    }
}
