package com.aether.core.media.container

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class IsoBmffTest {
    private fun mp4(moovFirst: Boolean): ByteArray {
        val ftyp = BoxWriter().box("ftyp") { fourcc("isom").u32(512).fourcc("isom").fourcc("mp42") }.toByteArray()
        val moov = BoxWriter().box("moov") {
            box("mvhd") { bytes(ByteArray(20)) }
            box("trak") { box("tkhd") { bytes(ByteArray(8)) } }
        }.toByteArray()
        val mdat = BoxWriter().box("mdat") { bytes(ByteArray(300) { it.toByte() }) }.toByteArray()
        return if (moovFirst) ftyp + moov + mdat else ftyp + mdat + moov
    }

    @Test
    fun `detects fast start ordering`() {
        assertTrue(IsoBmff.isFastStart(SeekableSource.of(mp4(true))))
        assertFalse(IsoBmff.isFastStart(SeekableSource.of(mp4(false))))
    }

    @Test
    fun `walks nested containers`() {
        val src = SeekableSource.of(mp4(true))
        assertEquals(listOf("ftyp", "moov", "mdat"), IsoBmff.boxes(src).map { it.type })
        assertNotNull(IsoBmff.find(src, listOf("moov", "trak", "tkhd")))
    }

    @Test
    fun `supports largesize and to-end boxes`() {
        val large = BoxWriter().u32(1).fourcc("free").u32(0).u32(24).bytes(ByteArray(8)).toByteArray()
        val toEnd = BoxWriter().u32(0).fourcc("mdat").bytes(ByteArray(10)).toByteArray()
        val boxes = IsoBmff.boxes(SeekableSource.of(large + toEnd))
        assertEquals(24, boxes[0].size)
        assertEquals(16, boxes[0].headerSize)
        assertEquals(18, boxes[1].size)
    }

    @Test
    fun `rejects corrupt sizes`() {
        assertThrows<java.io.IOException> { IsoBmff.boxes(SeekableSource.of(BoxWriter().u32(100).fourcc("moov").toByteArray())) }
    }

    @Test
    fun `avif writer produces a self-consistent still image container`() {
        val av1c = byteArrayOf(0x81.toByte(), 0x00, 0x0C, 0x00)
        // Temporal delimiter (type 2, size 0) + a frame OBU (type 6) of 5 bytes.
        val tu = byteArrayOf(0x12, 0x00) + byteArrayOf(0x32, 0x05, 1, 2, 3, 4, 5)
        val payload = Av1.stripTemporalDelimiters(tu)
        assertEquals(listOf(6), Av1.parseObus(payload).map { it.type })
        val file = AvifWriter.write(640, 480, av1c, payload)
        val src = SeekableSource.of(file)
        assertEquals(listOf("ftyp", "meta", "mdat"), IsoBmff.boxes(src).map { it.type })
        val ftyp = IsoBmff.boxes(src)[0]
        assertEquals("avif", String(src.read(ftyp.payloadOffset, 4)))
        val meta = IsoBmff.find(src, listOf("meta"))!!
        val iloc = IsoBmff.children(src, meta).first { it.type == "iloc" }
        val body = src.read(iloc.payloadOffset, iloc.payloadSize.toInt())
        val offset = IsoBmff.u32(body, 4 + 2 + 2 + 2 + 2 + 2)
        val length = IsoBmff.u32(body, 4 + 2 + 2 + 2 + 2 + 2 + 4)
        assertEquals(payload.size.toLong(), length)
        assertArrayEquals(payload, src.read(offset, length.toInt()))
        val ipco = IsoBmff.find(src, listOf("meta", "iprp", "ipco"))!!
        assertEquals(listOf("av1C", "ispe", "pixi"), IsoBmff.children(src, ipco).map { it.type })
    }
}
