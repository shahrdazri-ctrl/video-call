package com.aether.core.media.container

import java.io.ByteArrayOutputStream

/** AV1 low-overhead bitstream helpers for packaging encoder output into AVIF items. */
object Av1 {
    const val OBU_SEQUENCE_HEADER = 1
    const val OBU_TEMPORAL_DELIMITER = 2

    /** av1C records start with marker=1, version=1. */
    fun isAv1ConfigRecord(bytes: ByteArray): Boolean = bytes.size >= 4 && (bytes[0].toInt() and 0xFF) == 0x81

    class Obu(val type: Int, val bytes: ByteArray)

    /** Splits a temporal unit into OBUs; every OBU must carry `obu_has_size_field` (MediaCodec always sets it). */
    fun parseObus(data: ByteArray): List<Obu> {
        val out = ArrayList<Obu>()
        var pos = 0
        while (pos < data.size) {
            val header = data[pos].toInt() and 0xFF
            require(header and 0x80 == 0) { "forbidden bit set" }
            val type = (header shr 3) and 0x0F
            val hasExtension = header and 0x04 != 0
            val hasSize = header and 0x02 != 0
            require(hasSize) { "OBU without size field" }
            var p = pos + 1 + if (hasExtension) 1 else 0
            var size = 0L
            var shift = 0
            while (true) {
                require(p < data.size) { "truncated leb128" }
                val b = data[p++].toInt() and 0xFF
                size = size or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) break
                shift += 7
                require(shift < 56) { "leb128 too long" }
            }
            val end = p + size
            require(end <= data.size) { "OBU overruns buffer" }
            out += Obu(type, data.copyOfRange(pos, end.toInt()))
            pos = end.toInt()
        }
        return out
    }

    /** AVIF item payloads must not contain temporal delimiters (ISO/IEC 23000-22 / AV1-ISOBMFF §2.4). */
    fun stripTemporalDelimiters(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(data.size)
        parseObus(data).filter { it.type != OBU_TEMPORAL_DELIMITER }.forEach { out.write(it.bytes) }
        return out.toByteArray()
    }
}

/**
 * Writes a minimal, spec-conformant single-image AVIF (`ftyp avif` + `meta{hdlr,pitm,iloc,iinf,iprp}` + `mdat`), the
 * same layout libavif emits for a still image without alpha: one `av01` item with `av1C`, `ispe` and `pixi`.
 */
object AvifWriter {
    fun write(width: Int, height: Int, av1Config: ByteArray, itemData: ByteArray): ByteArray {
        require(width > 0 && height > 0) { "empty image" }
        require(Av1.isAv1ConfigRecord(av1Config)) { "av1C record expected" }
        val ftyp = BoxWriter().box("ftyp") {
            fourcc("avif").u32(0).fourcc("avif").fourcc("mif1").fourcc("miaf")
        }.toByteArray()
        // iloc needs the absolute mdat payload offset, which depends on the meta size: build meta once with a
        // placeholder (fixed-width field), then again with the real offset.
        val metaProbe = meta(width, height, av1Config, 0, itemData.size)
        val dataOffset = ftyp.size + metaProbe.size + 8
        val meta = meta(width, height, av1Config, dataOffset, itemData.size)
        check(meta.size == metaProbe.size) { "meta size changed" }
        val mdat = BoxWriter().box("mdat") { bytes(itemData) }.toByteArray()
        return ftyp + meta + mdat
    }

    private fun meta(width: Int, height: Int, av1Config: ByteArray, offset: Int, length: Int): ByteArray =
        BoxWriter().fullBox("meta", 0, 0) {
            fullBox("hdlr", 0, 0) {
                u32(0).fourcc("pict").u32(0).u32(0).u32(0).cstring("")
            }
            fullBox("pitm", 0, 0) { u16(ITEM_ID) }
            fullBox("iloc", 0, 0) {
                u8(0x44) // offset_size = 4, length_size = 4
                u8(0x00) // base_offset_size = 0, reserved
                u16(1) // item_count
                u16(ITEM_ID).u16(0) // item_ID, data_reference_index
                u16(1) // extent_count
                u32(offset).u32(length)
            }
            fullBox("iinf", 0, 0) {
                u16(1)
                fullBox("infe", 2, 0) { u16(ITEM_ID).u16(0).fourcc("av01").cstring("") }
            }
            box("iprp") {
                box("ipco") {
                    box("av1C") { bytes(av1Config) }
                    fullBox("ispe", 0, 0) { u32(width).u32(height) }
                    fullBox("pixi", 0, 0) { u8(3).u8(8).u8(8).u8(8) }
                }
                fullBox("ipma", 0, 0) {
                    u32(1) // entry_count
                    u16(ITEM_ID)
                    u8(3) // association_count
                    u8(0x81) // essential, property 1 (av1C)
                    u8(0x02) // ispe
                    u8(0x03) // pixi
                }
            }
        }.toByteArray()

    private const val ITEM_ID = 1
}
