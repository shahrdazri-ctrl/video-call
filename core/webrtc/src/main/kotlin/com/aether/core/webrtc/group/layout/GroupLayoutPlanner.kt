package com.aether.core.webrtc.group.layout

import com.aether.core.webrtc.group.TileViewport
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

enum class GroupLayoutMode { GRID, SPOTLIGHT }

data class GridShape(val columns: Int, val rows: Int) {
    val capacity: Int get() = columns * rows
}

/** One tile in pixels, relative to the call surface. */
data class TileRect(val participantId: String, val x: Int, val y: Int, val width: Int, val height: Int, val screenShare: Boolean = false)

data class GroupLayout(
    val mode: GroupLayoutMode,
    val tiles: ImmutableList<TileRect>,
    /** Members not on the main area, shown as small thumbnails along the bottom. */
    val filmstrip: ImmutableList<String> = persistentListOf(),
    val page: Int = 0,
    val pageCount: Int = 1,
) {
    /** Visible tiles for [com.aether.core.webrtc.group.LiveKitGroupCall.setVisibleTiles], main area first. */
    fun viewports(filmstripTilePx: Int): List<TileViewport> =
        tiles.map { TileViewport(it.participantId, it.width, it.height, it.screenShare) } +
            filmstrip.map { TileViewport(it, filmstripTilePx, filmstripTilePx) }
}

/**
 * Adaptive grid / spotlight geometry (Phase 154): 1 → full screen, 2 → split, 3–4 → 2×2, 5–6 → 3×2, 7–8 → 4×2
 * (rows and columns swap in portrait); more than 8 members page through grids of 8. Spotlight puts the pinned member,
 * a screen share or the active speaker on the main area with everyone else in the filmstrip.
 */
object GroupLayoutPlanner {
    const val MAX_GRID = 8
    private const val GAP_PX = 8

    fun shapeFor(count: Int, portrait: Boolean): GridShape {
        val landscape = when {
            count <= 1 -> GridShape(1, 1)
            count == 2 -> GridShape(2, 1)
            count <= 4 -> GridShape(2, 2)
            count <= 6 -> GridShape(3, 2)
            else -> GridShape(4, 2)
        }
        return if (portrait) GridShape(landscape.rows, landscape.columns) else landscape
    }

    fun layout(
        orderedIds: List<String>,
        mode: GroupLayoutMode,
        widthPx: Int,
        heightPx: Int,
        page: Int = 0,
        screenShareId: String? = null,
        filmstripCapacity: Int = 6,
    ): GroupLayout {
        if (orderedIds.isEmpty()) return GroupLayout(mode, persistentListOf())
        val portrait = heightPx >= widthPx
        val spotlight = mode == GroupLayoutMode.SPOTLIGHT || screenShareId != null
        if (spotlight && orderedIds.size > 1) {
            val main = screenShareId ?: orderedIds.first()
            val rest = orderedIds.filter { it != main || screenShareId != null }.take(filmstripCapacity)
            val tile = TileRect(main, 0, 0, widthPx, heightPx, screenShare = screenShareId != null)
            return GroupLayout(GroupLayoutMode.SPOTLIGHT, persistentListOf(tile), rest.toImmutableList())
        }
        val pageCount = max(1, ceil(orderedIds.size / MAX_GRID.toDouble()).toInt())
        val current = page.coerceIn(0, pageCount - 1)
        val members = orderedIds.drop(current * MAX_GRID).take(MAX_GRID)
        val shape = shapeFor(members.size, portrait)
        val cellW = (widthPx - GAP_PX * (shape.columns - 1)) / shape.columns
        val cellH = (heightPx - GAP_PX * (shape.rows - 1)) / shape.rows
        val tiles = members.mapIndexed { i, id ->
            val row = i / shape.columns
            val inRow = min(shape.columns, members.size - row * shape.columns)
            // Centre a short last row.
            val rowOffset = (shape.columns - inRow) * (cellW + GAP_PX) / 2
            val col = i % shape.columns
            TileRect(id, rowOffset + col * (cellW + GAP_PX), row * (cellH + GAP_PX), cellW, cellH)
        }
        return GroupLayout(GroupLayoutMode.GRID, tiles.toImmutableList(), page = current, pageCount = pageCount)
    }

    /** Glow ring intensity 0–1 from LiveKit's audio level (0–1, roughly perceptual), with a noise gate. */
    fun glow(audioLevel: Float, speaking: Boolean): Float {
        if (!speaking) return 0f
        return ((audioLevel - GLOW_GATE) / (1f - GLOW_GATE)).coerceIn(GLOW_MIN, 1f)
    }

    private const val GLOW_GATE = 0.02f
    private const val GLOW_MIN = 0.25f
}
