package com.aether.core.media.container

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Fast-start (`qt-faststart`-style) MP4 rewriter: moves `moov` in front of `mdat` and shifts every chunk offset
 * (`stco` / `co64`) by the bytes inserted before the media data, upgrading `stco` to `co64` if a shifted offset no
 * longer fits 32 bits. Media3's `InAppMp4Muxer` already reserves space for a leading `moov`, so the transcoder only
 * calls this when [IsoBmff.isFastStart] reports a trailing `moov` (e.g. a platform `MediaMuxer` fallback).
 */
object Mp4FastStart {
    private val pathContainers = setOf("moov", "trak", "mdia", "minf", "stbl")

    /** @return true if [output] was written (input was not fast-start), false if [input] was already fast-start. */
    fun rewrite(input: File, output: File): Boolean = SeekableSource.of(input).use { src ->
        val top = IsoBmff.boxes(src)
        val moovIndex = top.indexOfFirst { it.type == "moov" }
        val firstMdat = top.indexOfFirst { it.type == "mdat" }
        if (moovIndex < 0) throw IOException("no moov box")
        if (firstMdat < 0 || moovIndex < firstMdat) return false
        if (top.count { it.type == "moov" } != 1) throw IOException("multiple moov boxes")
        val moovBox = top[moovIndex]
        if (moovBox.size > Int.MAX_VALUE) throw IOException("moov too large")
        val moovBytes = src.read(moovBox.offset, moovBox.size.toInt())
        // Everything before the first mdat stays; moov goes right before it; the rest keeps its order.
        val head = top.subList(0, firstMdat)
        val tail = top.subList(firstMdat, top.size).filter { it.type != "moov" }
        var upgrade = false
        var newMoov: ByteArray
        while (true) {
            val delta = patchedSize(moovBytes, upgrade).toLong()
            val result = patch(moovBytes, delta, upgrade)
            if (result == null) {
                check(!upgrade) { "co64 cannot overflow" }
                upgrade = true
                continue
            }
            newMoov = result
            break
        }
        RandomAccessFile(output, "rw").use { out ->
            out.setLength(0)
            head.forEach { copy(src, it, out) }
            out.write(newMoov)
            tail.forEach { copy(src, it, out) }
        }
        true
    }

    private fun copy(src: SeekableSource, box: IsoBox, out: RandomAccessFile) {
        var pos = box.offset
        while (pos < box.end) {
            val n = minOf(COPY_BUFFER.toLong(), box.end - pos).toInt()
            out.write(src.read(pos, n))
            pos += n
        }
    }

    /** Size of moov after patching (grows only when stco tables are upgraded to co64). */
    private fun patchedSize(moov: ByteArray, upgrade: Boolean): Int =
        checkNotNull(patchBox(moov, 0, moov.size, 0, upgrade, dryRun = true)).size

    private fun patch(moov: ByteArray, delta: Long, upgrade: Boolean): ByteArray? =
        patchBox(moov, 0, moov.size, delta, upgrade, dryRun = false)

    /** Rebuilds the box at [start] (length [len]); null if a 32-bit offset would overflow without [upgrade]. */
    private fun patchBox(b: ByteArray, start: Int, len: Int, delta: Long, upgrade: Boolean, dryRun: Boolean): ByteArray? {
        val src = SeekableSource.of(b)
        val box = IsoBmff.boxes(src, start.toLong(), (start + len).toLong()).single()
        return when (box.type) {
            in pathContainers -> {
                val children = IsoBmff.boxes(src, box.payloadOffset, box.end)
                val body = BoxWriter()
                for (child in children) {
                    body.bytes(patchBox(b, child.offset.toInt(), child.size.toInt(), delta, upgrade, dryRun) ?: return null)
                }
                BoxWriter().box(box.type) { bytes(body.toByteArray()) }.toByteArray()
            }
            "stco" -> {
                val p = box.payloadOffset.toInt()
                val count = IsoBmff.u32(b, p + 4).toInt()
                val offsets = LongArray(count) { IsoBmff.u32(b, p + 8 + it * 4) + delta }
                if (upgrade) {
                    BoxWriter().fullBox("co64", 0, 0) {
                        u32(count)
                        offsets.forEach { u32(it ushr 32).u32(it and 0xFFFFFFFFL) }
                    }.toByteArray()
                } else {
                    if (!dryRun && offsets.any { it > 0xFFFFFFFFL }) return null
                    BoxWriter().fullBox("stco", 0, 0) {
                        u32(count)
                        offsets.forEach { u32(it) }
                    }.toByteArray()
                }
            }
            "co64" -> {
                val p = box.payloadOffset.toInt()
                val count = IsoBmff.u32(b, p + 4).toInt()
                BoxWriter().fullBox("co64", 0, 0) {
                    u32(count)
                    for (i in 0 until count) {
                        val v = IsoBmff.u64(b, p + 8 + i * 8) + delta
                        u32(v ushr 32).u32(v and 0xFFFFFFFFL)
                    }
                }.toByteArray()
            }
            else -> b.copyOfRange(start, start + len)
        }
    }

    private const val COPY_BUFFER = 256 * 1024
}
