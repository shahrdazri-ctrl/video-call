package com.aether.core.media.container

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Random-access byte source for box parsing (files and in-memory buffers). */
interface SeekableSource : Closeable {
    val length: Long

    /** Reads exactly [count] bytes at [position] or throws [IOException]. */
    fun read(position: Long, count: Int): ByteArray

    companion object {
        fun of(bytes: ByteArray): SeekableSource = object : SeekableSource {
            override val length: Long = bytes.size.toLong()

            override fun read(position: Long, count: Int): ByteArray {
                if (position < 0 || position + count > bytes.size) throw IOException("read past end")
                return bytes.copyOfRange(position.toInt(), position.toInt() + count)
            }

            override fun close() = Unit
        }

        fun of(file: File): SeekableSource = object : SeekableSource {
            private val raf = RandomAccessFile(file, "r")
            override val length: Long = raf.length()

            override fun read(position: Long, count: Int): ByteArray {
                if (position < 0 || position + count > length) throw IOException("read past end")
                val out = ByteArray(count)
                raf.seek(position)
                raf.readFully(out)
                return out
            }

            override fun close() = raf.close()
        }
    }
}

/** One ISO base media file format box (`size` includes the header; `headerSize` is 8 or 16). */
data class IsoBox(val type: String, val offset: Long, val size: Long, val headerSize: Int) {
    val payloadOffset: Long get() = offset + headerSize
    val payloadSize: Long get() = size - headerSize
    val end: Long get() = offset + size
}

/**
 * Minimal ISO-BMFF (MP4 / HEIF / AVIF) box walker: 32-bit sizes, 64-bit `largesize`, and size 0 ("to end of
 * file"). Used to verify fast-start (`moov` before `mdat`) on transcoded videos and to validate AVIF output.
 */
object IsoBmff {
    /** Container boxes whose payload is a plain list of child boxes. */
    private val plainContainers =
        setOf("moov", "trak", "mdia", "minf", "stbl", "edts", "dinf", "udta", "iprp", "ipco", "mvex", "moof", "traf")

    fun boxes(source: SeekableSource, start: Long = 0, end: Long = source.length): List<IsoBox> {
        val out = ArrayList<IsoBox>()
        var pos = start
        while (pos + 8 <= end) {
            val header = source.read(pos, 8)
            var size = u32(header, 0)
            val type = String(header, 4, 4, Charsets.US_ASCII)
            var headerSize = 8
            if (size == 1L) {
                size = u64(source.read(pos + 8, 8), 0)
                headerSize = 16
            } else if (size == 0L) {
                size = end - pos
            }
            if (size < headerSize || pos + size > end) throw IOException("corrupt box '$type' at $pos")
            out += IsoBox(type, pos, size, headerSize)
            pos += size
        }
        return out
    }

    /** Children of [box]; `meta` is a FullBox, so its children start 4 bytes later. */
    fun children(source: SeekableSource, box: IsoBox): List<IsoBox> {
        val skip = when (box.type) {
            "meta" -> 4
            in plainContainers -> 0
            else -> throw IllegalArgumentException("'${box.type}' is not a container box")
        }
        return boxes(source, box.payloadOffset + skip, box.end)
    }

    fun find(source: SeekableSource, path: List<String>): IsoBox? {
        var level = boxes(source)
        var found: IsoBox? = null
        for ((i, type) in path.withIndex()) {
            found = level.firstOrNull { it.type == type } ?: return null
            if (i < path.lastIndex) level = children(source, found)
        }
        return found
    }

    /** True when the movie header precedes the media data, so a progressive download can start playback at once. */
    fun isFastStart(source: SeekableSource): Boolean {
        val top = boxes(source)
        val moov = top.indexOfFirst { it.type == "moov" }
        val mdat = top.indexOfFirst { it.type == "mdat" }
        return moov >= 0 && (mdat < 0 || moov < mdat)
    }

    fun isFastStart(file: File): Boolean = SeekableSource.of(file).use { isFastStart(it) }

    internal fun u32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFF) shl 24) or ((b[o + 1].toLong() and 0xFF) shl 16) or
            ((b[o + 2].toLong() and 0xFF) shl 8) or (b[o + 3].toLong() and 0xFF)

    internal fun u64(b: ByteArray, o: Int): Long = (u32(b, o) shl 32) or u32(b, o + 4)
}

/** Big-endian box builder for writing ISO-BMFF structures. */
class BoxWriter {
    private val out = ByteArrayOutputStream()

    val size: Int get() = out.size()

    fun u8(v: Int) = apply { out.write(v and 0xFF) }

    fun u16(v: Int) = apply { u8(v shr 8).u8(v) }

    fun u32(v: Long) = apply { u16((v shr 16).toInt()).u16(v.toInt()) }

    fun u32(v: Int) = u32(v.toLong() and 0xFFFFFFFFL)

    fun fourcc(s: String) = apply {
        require(s.length == 4) { "fourcc must be 4 chars" }
        out.write(s.toByteArray(Charsets.US_ASCII))
    }

    fun bytes(b: ByteArray) = apply { out.write(b) }

    fun cstring(s: String) = apply { bytes(s.toByteArray(Charsets.UTF_8)).u8(0) }

    fun box(type: String, body: BoxWriter.() -> Unit) = apply {
        val inner = BoxWriter().apply(body).toByteArray()
        u32(inner.size + 8).fourcc(type).bytes(inner)
    }

    fun fullBox(type: String, version: Int, flags: Int, body: BoxWriter.() -> Unit) = box(type) {
        u8(version).u8(flags shr 16).u16(flags)
        body()
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}
