package com.aether.core.media.album

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.ln

/** One placed tile, in px relative to the album's top-left. [corners] flags which album corners it owns. */
@Immutable
data class AlbumCell(val index: Int, val x: Float, val y: Float, val width: Float, val height: Float, val corners: Int) {
    companion object {
        const val TOP_START = 1
        const val TOP_END = 2
        const val BOTTOM_START = 4
        const val BOTTOM_END = 8
    }
}

@Immutable
data class AlbumGeometry(val cells: List<AlbumCell>, val width: Float, val height: Float)

/**
 * Justified-row mosaic for 2–10 items: every split of the items into rows of 1–4 (order preserved) is scored, and
 * the one whose rows are closest to a comfortable height, with the total near the target aspect and no tiny or huge
 * tiles, wins. Rows scale exactly to the full width, so there are no gaps except the [spacing].
 */
object AlbumLayout {
    const val MIN_ITEMS = 2
    const val MAX_ITEMS = 10
    private const val MAX_PER_ROW = 4
    private const val MIN_ASPECT = 0.4f
    private const val MAX_ASPECT = 2.5f

    /** Lays out items with display aspect ratios [aspects] (w/h) into a box [width] wide and at most [maxHeight] tall. */
    fun compute(aspects: List<Float>, width: Float, maxHeight: Float, spacing: Float): AlbumGeometry {
        require(aspects.isNotEmpty()) { "empty album" }
        val a = aspects.map { it.coerceIn(MIN_ASPECT, MAX_ASPECT) }
        val best = partitions(a.size).minBy { cost(it, a, width, maxHeight, spacing) }
        return place(best, a, width, maxHeight, spacing)
    }

    /** All ordered splits of n items into rows of 1..[MAX_PER_ROW]. */
    internal fun partitions(n: Int): List<List<Int>> {
        if (n == 0) return listOf(emptyList())
        val out = ArrayList<List<Int>>()
        for (first in 1..minOf(MAX_PER_ROW, n)) {
            for (rest in partitions(n - first)) out += listOf(first) + rest
        }
        return out
    }

    private fun rowHeights(rows: List<Int>, a: List<Float>, width: Float, spacing: Float): List<Float> {
        var start = 0
        return rows.map { count ->
            val sum = (start until start + count).sumOf { a[it].toDouble() }.toFloat()
            start += count
            (width - spacing * (count - 1)) / sum
        }
    }

    private fun cost(rows: List<Int>, a: List<Float>, width: Float, maxHeight: Float, spacing: Float): Float {
        val heights = rowHeights(rows, a, width, spacing)
        val total = heights.sum() + spacing * (rows.size - 1)
        val ideal = width / IDEAL_ROW_ASPECT
        // Rows near an ideal height (log-scale distance), total not overflowing, rows balanced, prefer fewer
        // single-item rows below the first.
        var c = heights.sumOf { abs(ln((it / ideal).toDouble())) }.toFloat()
        if (total > maxHeight) c += (total - maxHeight) / maxHeight * OVERFLOW_PENALTY
        c += (heights.max() - heights.min()) / ideal * BALANCE_WEIGHT
        c += rows.drop(1).count { it == 1 } * LONELY_PENALTY
        return c
    }

    private fun place(rows: List<Int>, a: List<Float>, width: Float, maxHeight: Float, spacing: Float): AlbumGeometry {
        val raw = rowHeights(rows, a, width, spacing)
        val total = raw.sum() + spacing * (rows.size - 1)
        // If the best layout is still too tall, shrink rows uniformly and stretch tiles horizontally (crop).
        val scale = if (total > maxHeight) (maxHeight - spacing * (rows.size - 1)) / raw.sum() else 1f
        val cells = ArrayList<AlbumCell>(a.size)
        var y = 0f
        var index = 0
        rows.forEachIndexed { r, count ->
            val h = raw[r] * scale
            val sum = (index until index + count).sumOf { a[it].toDouble() }.toFloat()
            var x = 0f
            val usable = width - spacing * (count - 1)
            for (k in 0 until count) {
                val w = if (k == count - 1) width - x else usable * a[index] / sum
                var corners = 0
                if (r == 0 && k == 0) corners = corners or AlbumCell.TOP_START
                if (r == 0 && k == count - 1) corners = corners or AlbumCell.TOP_END
                if (r == rows.lastIndex && k == 0) corners = corners or AlbumCell.BOTTOM_START
                if (r == rows.lastIndex && k == count - 1) corners = corners or AlbumCell.BOTTOM_END
                cells += AlbumCell(index, x, y, w, h, corners)
                x += w + spacing
                index++
            }
            y += h + spacing
        }
        return AlbumGeometry(cells, width, y - spacing)
    }

    private const val IDEAL_ROW_ASPECT = 2.2f
    private const val OVERFLOW_PENALTY = 6f
    private const val BALANCE_WEIGHT = 0.6f
    private const val LONELY_PENALTY = 0.35f
}

/** A message-level item that may join an album. */
data class AlbumCandidate(val id: String, val albumKey: String?, val isVisualMedia: Boolean)

/**
 * Groups consecutive visual media sent together (same [AlbumCandidate.albumKey]) into albums of 2–10; larger
 * batches split into chunks of 10 (a trailing single item stays standalone).
 */
object AlbumGrouper {
    fun group(items: List<AlbumCandidate>): List<List<AlbumCandidate>> {
        val out = ArrayList<List<AlbumCandidate>>()
        var run = ArrayList<AlbumCandidate>()
        fun flush() {
            run.chunked(AlbumLayout.MAX_ITEMS).forEach { chunk ->
                if (chunk.size >= AlbumLayout.MIN_ITEMS) out += chunk else chunk.forEach { out += listOf(it) }
            }
            run = ArrayList()
        }
        for (item in items) {
            val joins = item.isVisualMedia && item.albumKey != null && run.isNotEmpty() && run.last().albumKey == item.albumKey
            if (!joins) flush()
            run += item
            if (!(item.isVisualMedia && item.albumKey != null)) flush()
        }
        flush()
        return out
    }
}
