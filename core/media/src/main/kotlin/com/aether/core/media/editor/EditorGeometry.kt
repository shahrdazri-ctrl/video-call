package com.aether.core.media.editor

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Pure crop/stroke geometry shared by the preview and the off-main renderer. */
object EditorGeometry {
    /**
     * Largest centered crop of the given [aspect] (width/height in pixels) inside [current], for an image of
     * [imageW]×[imageH] pixels. FREE keeps [current]; ORIGINAL resets to the full image.
     */
    fun applyAspect(current: NRect, aspect: AspectPreset, imageW: Int, imageH: Int): NRect {
        if (aspect == AspectPreset.FREE) return current
        if (aspect == AspectPreset.ORIGINAL) return NRect.FULL
        val ratio = checkNotNull(aspect.ratio)
        val curW = current.width * imageW
        val curH = current.height * imageH
        val (w, h) = if (curW / curH > ratio) curH * ratio to curH else curW to curW / ratio
        val cx = (current.left + current.right) / 2 * imageW
        val cy = (current.top + current.bottom) / 2 * imageH
        val left = (cx - w / 2).coerceIn(0f, imageW - w)
        val top = (cy - h / 2).coerceIn(0f, imageH - h)
        return NRect(left / imageW, top / imageH, (left + w) / imageW, (top + h) / imageH)
    }

    /**
     * Moves one crop edge/corner by ([dx], [dy]) normalized, keeping a minimum size and the aspect ratio when locked.
     * [handle] bit flags: [LEFT], [TOP], [RIGHT], [BOTTOM]; all four = move the whole rect.
     */
    fun dragCrop(rect: NRect, handle: Int, dx: Float, dy: Float, aspectWOverH: Float?, imageW: Int, imageH: Int): NRect {
        if (handle == ALL) {
            val mx = dx.coerceIn(-rect.left, 1f - rect.right)
            val my = dy.coerceIn(-rect.top, 1f - rect.bottom)
            return NRect(rect.left + mx, rect.top + my, rect.right + mx, rect.bottom + my)
        }
        var l = rect.left
        var t = rect.top
        var r = rect.right
        var b = rect.bottom
        if (handle and LEFT != 0) l = (l + dx).coerceIn(0f, r - MIN_SIZE)
        if (handle and RIGHT != 0) r = (r + dx).coerceIn(l + MIN_SIZE, 1f)
        if (handle and TOP != 0) t = (t + dy).coerceIn(0f, b - MIN_SIZE)
        if (handle and BOTTOM != 0) b = (b + dy).coerceIn(t + MIN_SIZE, 1f)
        val free = NRect(l, t, r, b)
        if (aspectWOverH == null) return free
        // Re-impose the ratio by shrinking the dimension that overshoots, anchored at the fixed edges.
        val wPx = free.width * imageW
        val hPx = free.height * imageH
        return if (wPx / hPx > aspectWOverH) {
            val newW = hPx * aspectWOverH / imageW
            if (handle and LEFT != 0) free.copy(left = free.right - newW) else free.copy(right = free.left + newW)
        } else {
            val newH = wPx / aspectWOverH / imageH
            if (handle and TOP != 0) free.copy(top = free.bottom - newH) else free.copy(bottom = free.top + newH)
        }
    }

    /** Drops points closer than [minDistance] (normalized) to the last kept point; always keeps the endpoints. */
    fun decimate(points: List<NPoint>, minDistance: Float): List<NPoint> {
        if (points.size <= 2) return points
        val out = ArrayList<NPoint>(points.size)
        out += points.first()
        for (i in 1 until points.lastIndex) {
            val p = points[i]
            val last = out.last()
            if (hypot(p.x - last.x, p.y - last.y) >= minDistance) out += p
        }
        out += points.last()
        return out
    }

    /** Pixel size of the cropped output for an image of [w]×[h] after rotation, capped to [maxEdge]. */
    fun outputSize(crop: NRect, w: Int, h: Int, maxEdge: Int): Pair<Int, Int> {
        val cw = max(1f, crop.width * w)
        val ch = max(1f, crop.height * h)
        val scale = min(1f, maxEdge / max(cw, ch))
        return max(1, (cw * scale).toInt()) to max(1, (ch * scale).toInt())
    }

    const val LEFT = 1
    const val TOP = 2
    const val RIGHT = 4
    const val BOTTOM = 8
    const val ALL = LEFT or TOP or RIGHT or BOTTOM
    const val MIN_SIZE = 0.08f
}
