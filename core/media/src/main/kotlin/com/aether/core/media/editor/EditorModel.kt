package com.aether.core.media.editor

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** A point in normalized image coordinates ([0,1] on both axes of the *rotated, uncropped* image). */
@Immutable
data class NPoint(val x: Float, val y: Float)

/** Normalized rectangle in the rotated image. */
@Immutable
data class NRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    companion object {
        val FULL = NRect(0f, 0f, 1f, 1f)
    }
}

enum class AspectPreset(val ratio: Float?) {
    FREE(null),
    ORIGINAL(null),
    SQUARE(1f),
    FOUR_THREE(4f / 3f),
    THREE_FOUR(3f / 4f),
    SIXTEEN_NINE(16f / 9f),
    NINE_SIXTEEN(9f / 16f),
}

enum class BrushKind {
    PEN,
    HIGHLIGHTER,

    /** Privacy brush: everything under the stroke is Gaussian-like blurred beyond recognition. */
    BLUR,

    /** Privacy brush: mosaic pixelation. */
    PIXELATE,
    ;

    val isPrivacy: Boolean get() = this == BLUR || this == PIXELATE
}

enum class TextStyleKind { PLAIN, OUTLINE, FILLED_BACKGROUND }

@Immutable
sealed interface EditorLayer {
    /** [widthFraction] is the brush diameter as a fraction of the image's shorter edge. */
    @Immutable
    data class Stroke(val kind: BrushKind, val points: ImmutableList<NPoint>, val color: Long, val widthFraction: Float) :
        EditorLayer

    /** [sizeFraction] is the text height as a fraction of the image's shorter edge. */
    @Immutable
    data class Text(
        val text: String,
        val center: NPoint,
        val color: Long,
        val style: TextStyleKind = TextStyleKind.FILLED_BACKGROUND,
        val sizeFraction: Float = 0.06f,
        val rotationDeg: Float = 0f,
    ) : EditorLayer

    @Immutable
    data class Stamp(val emoji: String, val center: NPoint, val sizeFraction: Float = 0.15f, val rotationDeg: Float = 0f) :
        EditorLayer
}

/** Everything needed to re-render an edit from the original (non-destructive). */
@Immutable
data class EditorDocument(
    val rotationQuarterTurns: Int = 0,
    val crop: NRect = NRect.FULL,
    val aspect: AspectPreset = AspectPreset.FREE,
    val layers: ImmutableList<EditorLayer> = persistentListOf(),
) {
    val isEdited: Boolean get() = rotationQuarterTurns % QUARTER_TURNS != 0 || crop != NRect.FULL || layers.isNotEmpty()

    fun withLayer(layer: EditorLayer) = copy(layers = (layers + layer).toImmutableList())

    fun replaceLayer(index: Int, layer: EditorLayer) =
        copy(layers = layers.mapIndexed { i, l -> if (i == index) layer else l }.toImmutableList())

    fun removeLayer(index: Int) = copy(layers = layers.filterIndexed { i, _ -> i != index }.toImmutableList())

    /** Rotates 90° clockwise; the crop rect and every layer coordinate rotate with the image. */
    fun rotateClockwise(): EditorDocument = copy(
        rotationQuarterTurns = (rotationQuarterTurns + 1) % QUARTER_TURNS,
        crop = NRect(1f - crop.bottom, crop.left, 1f - crop.top, crop.right),
        layers = layers.map { it.rotated() }.toImmutableList(),
    )

    private fun EditorLayer.rotated(): EditorLayer = when (this) {
        is EditorLayer.Stroke -> copy(points = points.map { it.rotateCw() }.toImmutableList())
        is EditorLayer.Text -> copy(center = center.rotateCw())
        is EditorLayer.Stamp -> copy(center = center.rotateCw())
    }

    private fun NPoint.rotateCw() = NPoint(1f - y, x)

    companion object {
        const val QUARTER_TURNS = 4
    }
}

/** Bounded undo/redo over immutable documents. */
@Immutable
data class EditorHistory(
    val current: EditorDocument = EditorDocument(),
    val undo: ImmutableList<EditorDocument> = persistentListOf(),
    val redo: ImmutableList<EditorDocument> = persistentListOf(),
) {
    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()

    fun push(next: EditorDocument): EditorHistory =
        if (next == current) this else EditorHistory(next, (undo + current).takeLast(LIMIT).toImmutableList(), persistentListOf())

    fun undo(): EditorHistory = if (!canUndo) {
        this
    } else {
        EditorHistory(undo.last(), undo.dropLast(1).toImmutableList(), (redo + current).toImmutableList())
    }

    fun redo(): EditorHistory = if (!canRedo) {
        this
    } else {
        EditorHistory(redo.last(), (undo + current).toImmutableList(), redo.dropLast(1).toImmutableList())
    }

    companion object {
        const val LIMIT = 50
    }
}
