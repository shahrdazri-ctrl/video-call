package com.aether.core.database.model

import com.aether.core.common.ConstantTime

/**
 * Immutable byte payload for BLOB columns (ThumbHash, waveforms, keys, hashes, serialized protobufs).
 *
 * Raw [ByteArray]s in data classes compare by reference, which breaks entity equality, Flow `distinctUntilChanged`
 * and list diffing. This wrapper copies on the way in and out and compares content in constant time, so it
 * is also safe for key material such as media keys.
 */
class ImmutableBytes private constructor(private val bytes: ByteArray) {
    val size: Int get() = bytes.size

    /** Returns a defensive copy; callers may wipe it after use. */
    fun toByteArray(): ByteArray = bytes.copyOf()

    override fun equals(other: Any?): Boolean = other is ImmutableBytes && ConstantTime.equals(bytes, other.bytes)

    override fun hashCode(): Int = bytes.contentHashCode()

    /** Never prints content: BLOBs may be keys or ciphertext (law 5). */
    override fun toString(): String = "ImmutableBytes(size=$size)"

    companion object {
        fun of(bytes: ByteArray): ImmutableBytes = ImmutableBytes(bytes.copyOf())
    }
}

fun ByteArray.toImmutableBytes(): ImmutableBytes = ImmutableBytes.of(this)
