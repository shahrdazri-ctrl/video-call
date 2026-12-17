package com.aether.core.media.container

import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class Mp4FastStartTest {
    @TempDir
    lateinit var dir: File

    private val ftyp = BoxWriter().box("ftyp") { fourcc("isom").u32(512).fourcc("isom") }.toByteArray()
    private val samples = listOf(ByteArray(100) { 1 }, ByteArray(80) { 2 }, ByteArray(60) { 3 })

    /** ftyp | mdat(samples) | moov(stco → sample offsets) — what MediaMuxer writes. */
    private fun slowStart(stcoBase: Long? = null): ByteArray {
        val mdat = BoxWriter().box("mdat") { samples.forEach { bytes(it) } }.toByteArray()
        var off = ftyp.size + 8L
        val offsets = samples.map { s -> (stcoBase ?: off).also { off += s.size } }
        val moov = BoxWriter().box("moov") {
            box("mvhd") { bytes(ByteArray(12)) }
            box("trak") {
                box("mdia") { box("minf") { box("stbl") { fullBox("stco", 0, 0) { u32(offsets.size); offsets.forEach { u32(it) } } } } }
            }
        }.toByteArray()
        return ftyp + mdat + moov
    }

    private fun chunkOffsets(file: File): List<Long> = SeekableSource.of(file).use { src ->
        val stbl = IsoBmff.find(src, listOf("moov", "trak", "mdia", "minf", "stbl"))!!
        val table = IsoBmff.children(src, stbl).single()
        val body = src.read(table.payloadOffset, table.payloadSize.toInt())
        val n = IsoBmff.u32(body, 4).toInt()
        if (table.type == "stco") List(n) { IsoBmff.u32(body, 8 + it * 4) } else List(n) { IsoBmff.u64(body, 8 + it * 8) }
    }

    @Test
    fun `relocates moov and shifts chunk offsets onto the same samples`() {
        val input = File(dir, "in.mp4").apply { writeBytes(slowStart()) }
        val output = File(dir, "out.mp4")
        assertFalse(IsoBmff.isFastStart(input))
        assertTrue(Mp4FastStart.rewrite(input, output))
        assertTrue(IsoBmff.isFastStart(output))
        assertEquals(input.length(), output.length())
        val bytes = output.readBytes()
        chunkOffsets(output).zip(samples).forEach { (offset, sample) ->
            assertArrayEquals(sample, bytes.copyOfRange(offset.toInt(), offset.toInt() + sample.size))
        }
    }

    @Test
    fun `already fast-start files are left alone`() {
        val input = File(dir, "in.mp4").apply { writeBytes(slowStart()) }
        val fixed = File(dir, "fixed.mp4")
        Mp4FastStart.rewrite(input, fixed)
        assertFalse(Mp4FastStart.rewrite(fixed, File(dir, "again.mp4")))
    }

    @Test
    fun `upgrades stco to co64 when shifted offsets overflow 32 bits`() {
        val input = File(dir, "in.mp4").apply { writeBytes(slowStart(stcoBase = 0xFFFFFFF0L)) }
        val output = File(dir, "out.mp4")
        assertTrue(Mp4FastStart.rewrite(input, output))
        SeekableSource.of(output).use { src ->
            val stbl = IsoBmff.find(src, listOf("moov", "trak", "mdia", "minf", "stbl"))!!
            assertEquals("co64", IsoBmff.children(src, stbl).single().type)
            val moov = IsoBmff.boxes(src).first { it.type == "moov" }
            assertEquals(0xFFFFFFF0L + moov.size, chunkOffsets(output).first())
        }
    }
}
