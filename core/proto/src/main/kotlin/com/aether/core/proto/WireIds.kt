package com.aether.core.proto

import com.aether.core.common.id.Ulid
import com.google.protobuf.ByteString

/**
 * Conversions between [Ulid] and the compact wire representation used by `aether_wire.proto`:
 * a single id is a raw 16-byte `bytes` field, a list of ids is one `bytes` field of N concatenated 16-byte ULIDs.
 */
object WireIds {
    /** Encodes one id as its 16 raw bytes. */
    fun Ulid.toByteString(): ByteString = ByteString.copyFrom(toBytes())

    /** Decodes a 16-byte id; throws [IllegalArgumentException] for any other length. */
    fun ByteString.toUlid(): Ulid {
        require(size() == Ulid.BYTES) { "wire id must be ${Ulid.BYTES} bytes, was ${size()}" }
        return Ulid.fromBytes(toByteArray())
    }

    /** Decodes a 16-byte id, or null when the field is unset (empty). */
    fun ByteString.toUlidOrNull(): Ulid? = if (isEmpty) null else toUlid()

    /** Packs ids into one concatenated `bytes` value (no per-item tag/length overhead). */
    fun packIds(ids: Collection<Ulid>): ByteString {
        val out = ByteArray(ids.size * Ulid.BYTES)
        ids.forEachIndexed { index, id -> id.toBytes().copyInto(out, index * Ulid.BYTES) }
        return ByteString.copyFrom(out)
    }

    /** Inverse of [packIds]; the length must be a multiple of 16. */
    fun unpackIds(packed: ByteString): List<Ulid> {
        require(packed.size() % Ulid.BYTES == 0) { "packed id list length ${packed.size()} is not a multiple of 16" }
        val raw = packed.toByteArray()
        return List(raw.size / Ulid.BYTES) { i -> Ulid.fromBytes(raw.copyOfRange(i * Ulid.BYTES, (i + 1) * Ulid.BYTES)) }
    }
}
